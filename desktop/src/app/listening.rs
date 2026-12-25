use super::*;
use crate::models::Listen;
use crate::player::PlayerSnapshot;

// One tracker per playback occurrence. The same song can occur twice in a queue.
pub(super) struct Listening {
    song: Item,
    position: f64,
    duration: f64,
    sampled: Instant,
    seek_sequence: u64,
    seconds: f64,
}

impl Listening {
    pub(super) fn new(song: Item) -> Self {
        Self {
            duration: song.duration,
            song,
            position: 0.,
            seek_sequence: 0,
            sampled: Instant::now(),
            seconds: 0.,
        }
    }

    fn observe(&mut self, snap: &PlayerSnapshot, now: Instant) -> bool {
        if snap.duration > 0. {
            self.duration = snap.duration;
        }
        if snap.paused || snap.seek_sequence != self.seek_sequence {
            self.seek_sequence = snap.seek_sequence;
            self.position = snap.position;
            self.sampled = now;
            return false;
        }
        if !snap.active || self.position == snap.position {
            return false;
        }
        let delta = snap.position - self.position;
        let elapsed = now.duration_since(self.sampled).as_secs_f64();
        self.position = snap.position;
        self.sampled = now;
        // mpv reports in steps. Ignore jumps, backwards seeks, and stalled clocks.
        if delta <= 0. || delta > elapsed + 0.5 {
            return false;
        }
        let first = self.seconds == 0.;
        self.seconds += delta;
        first
    }

    fn summary(&self, switched: bool) -> Option<Listen> {
        if self.seconds <= 0. || self.song.is_video() {
            return None;
        }
        let ratio = if self.duration > 0. {
            (self.seconds / self.duration).min(1.)
        } else {
            0.
        };
        Some(Listen {
            key: taste::recording_key(&self.song),
            artist: self.song.artist.clone(),
            seconds: (self.seconds * 10.).round() / 10.,
            ratio,
            skipped: switched && self.seconds < 30. && ratio < 0.5,
        })
    }
}

impl FlixisxApp {
    pub(super) fn sync_music(&mut self) {
        let Some(listen) = &mut self.listening else {
            return;
        };
        if listen.observe(&self.player.snapshot(), Instant::now()) {
            let song = listen.song.clone();
            self.discovery
                .local
                .retain(|t| taste::song_key(t) != taste::song_key(&song));
            self.discovery.local.insert(0, song);
            self.discovery.recent_offset = 0;
            self.discovery.local.truncate(20);
            self.update_profile();
        }
    }

    pub(super) fn finish_listen(&mut self, switched: bool) {
        let Some(listen) = self.listening.take() else {
            return;
        };
        let Some(event) = listen.summary(switched) else {
            return;
        };
        // A close, interruption or failed stream is not a vote against a song.
        if !event.skipped && event.seconds < 2. && event.ratio < 0.5 {
            return;
        }
        self.config.listens.insert(0, event.clone());
        self.config.listens.truncate(100);
        self.update_profile();
        let mut song = listen.song;
        Arc::make_mut(&mut song).duration = listen.duration;
        self.deferred_listens.push_back((song, event));
        if self.deferred_listens.len() > 100 {
            self.deferred_listens.pop_front();
        }
        self.report_listens();
    }

    // Offline activity is scoped to the current sign-in. Replay it in order once
    // a library request succeeds, keeping it entirely separate from the UI thread.
    pub(super) fn report_listens(&mut self) {
        if self.library_offline || self.deferred_listens.is_empty() {
            return;
        }
        let api = self.api.clone();
        let reports = std::mem::take(&mut self.deferred_listens);
        let previous = self.last_report.take();
        self.last_report = Some(self.rt.spawn(async move {
            if let Some(previous) = previous {
                let _ = previous.await;
            }
            for (song, event) in reports {
                if let Err(e) = api.record_listen(&song, &event).await {
                    eprintln!("Could not sync listening activity: {e}");
                }
            }
        }));
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn count_progress_without_buffering_pauses_or_seeks() {
        let mut play = Listening::new(Arc::new(Track::default()));
        let start = play.sampled;
        let mut snap = PlayerSnapshot {
            active: true,
            duration: 180.,
            ..Default::default()
        };
        assert!(play.summary(true).is_none());
        for (t, pos, paused, first) in [
            (1, 1., false, true),
            (8, 1., false, false),
            (9, 2., false, false),
            (12, 2., true, false),
            (13, 103., false, false),
            (14, 104., false, false),
            (15, 80., false, false),
            (16, 81., false, false),
        ] {
            snap.paused = paused;
            snap.position = pos;
            assert_eq!(play.observe(&snap, start + Duration::from_secs(t)), first);
        }
        snap.seek_sequence += 1;
        snap.position += 4.;
        play.observe(&snap, start + Duration::from_secs(50));
        assert_eq!(play.summary(true).unwrap().seconds, 4.);
        assert!(play.summary(true).unwrap().skipped);
        assert!(!play.summary(false).unwrap().skipped);
    }

    #[test]
    fn early_replacement_is_a_skip_but_a_short_song_can_finish() {
        let mut play = Listening::new(Arc::new(Track {
            duration: 20.,
            ..Default::default()
        }));
        play.seconds = 3.;
        assert!(play.summary(true).unwrap().skipped);
        play.seconds = 18.;
        assert!(!play.summary(true).unwrap().skipped);
        assert_eq!(play.summary(false).unwrap().ratio, 0.9);
        Arc::make_mut(&mut play.song).mime_type = "video/mp4".into();
        assert!(play.summary(true).is_none());
    }

    #[tokio::test]
    async fn offline_transition_records_a_single_youtube_skip() {
        let ctx = egui::Context::default();
        let mut app = FlixisxApp::with_config(&ctx, Handle::current(), AppConfig::default());
        app.library_offline = true;
        let mut play = Listening::new(Arc::new(Track {
            id: "youtube:123456789ab".to_string(),
            title: "Sky".into(),
            artist: "Cloud".into(),
            duration: 150.,
            ..Default::default()
        }));
        play.seconds = 7.;
        app.listening = Some(play);
        app.finish_listen(true);
        app.finish_listen(false);
        assert_eq!(app.deferred_listens.len(), 1);
        assert_eq!(app.config.listens.len(), 1);
        assert_eq!(app.deferred_listens[0].0.youtube_id(), Some("123456789ab"));
        assert!(app.deferred_listens[0].1.skipped);
        assert!(app.last_report.is_none());
    }
}
