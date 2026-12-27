use super::*;

pub(super) fn input(ui: &mut Ui, label: &str, hint: &str, value: &mut String) {
    ui.label(RichText::new(label).font(semibold(12.5)).color(INK_SOFT));
    let r = row(ui, 43.);
    ui.painter().rect_filled(r, 9, BG_ELEVATED);
    let area = r.shrink2(vec2(13., 0.));
    let focus = hit(ui, area, label);
    let mut child = ui.new_child(
        UiBuilder::new()
            .id_salt(label)
            .max_rect(area)
            .layout(Layout::left_to_right(Align::Center)),
    );
    let res = child.add(
        TextEdit::singleline(value)
            .frame(false)
            .desired_width(area.width())
            .font(FontId::proportional(14.))
            .hint_text(RichText::new(hint).size(14.).color(INK_DIM)),
    );
    if focus.clicked() {
        res.request_focus();
    }
    let outline = if res.has_focus() { ACCENT } else { BORDER };
    ui.painter()
        .rect_stroke(r, 9, Stroke::new(1.0_f32, outline), StrokeKind::Inside);
    ui.add_space(8.);
}

impl FlixisxApp {
    pub(super) fn sign_out(&mut self) {
        self.save_video_progress();
        self.finish_listen(false);
        self.config.listens.clear();
        self.deferred_listens.clear();
        self.player.stop();
        if let Some(job) = self.write_job.take() {
            job.abort();
        }
        self.editor = None;
        self.sharing = Default::default();
        self.movie = Default::default();
        self.refresh_queued = false;
        self.silent_sync = false;
        self.next_sync = None;
        self.cached_library = false;
        self.upload = None;
        self.notice = None;
        self.config.library_links.clear();
        self.config.last_session = None;
        self.copies = Default::default();
        self.config.token = None;
        self.config.refresh_token = None;
        self.api = FlixisxApi::new(&self.config.server_url, None);
        self.youtube.clear();
        self.save_config();
        // Drop any outstanding requests and artwork from the old account.
        (self.tx, self.rx) = mpsc::channel();
        self.covers = CoverCache::new();
        self.pending_favourites.clear();
        self.loading = false;
        self.resolving = false;
        self.session_epoch = self.session_epoch.wrapping_add(1);
        self.resolving_target = None;
        self.queue.clear();
        self.tracks.clear();
        self.playlists.clear();
        self.folders.clear();
        self.favourites.clear();
        self.taste = None;
        self.discovery = Discovery::default();
        self.transition = Default::default();
        self.offline = Default::default();
        self.library_offline = false;
        self.settings = Default::default();
        self.startup = None;
        self.current_track = None;
        self.now_playing = false;
        self.drawer = None;
        self.status_toast = None;
        self.password_input.clear();
        self.auth_elapsed = 0.;
        self.auth_signup = false;
        self.auth_show_pass = false;
        self.navigate(NavTab::Home);
    }
}
