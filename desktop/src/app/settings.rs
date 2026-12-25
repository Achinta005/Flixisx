mod services;

use super::offline::Mode;
use super::tabs::highlight;
use super::uploads::Load;
use super::*;
use crate::api::{Drive, DriveFolder};
use services::{Dialog, Release};

#[derive(Clone, Copy, Default, Hash, PartialEq, Eq)]
pub(super) enum Filter {
    #[default]
    All,
    Accounts,
    Drive,
    Library,
    Offline,
    About,
}

#[derive(Default)]
pub(super) struct Settings {
    pub filter: Filter,
    pub busy: bool,
    account: Load<(Option<String>, u128)>,
    drives: Load<Vec<Drive>>,
    release: Load<Option<Release>>,
    checking: bool,
    dialog: Option<Dialog>,
    disk: Load<(u64, u64)>,
}

fn card(ui: &mut Ui, label: &str, body: impl FnOnce(&mut Ui)) {
    let h = row(ui, 42.);
    text(
        ui.painter(),
        h.left_center(),
        label,
        display_font(17.),
        INK_PRIMARY,
    );
    Frame::new()
        .fill(BG_SURFACE)
        .stroke(Stroke::new(1_f32, BORDER))
        .inner_margin(Margin::symmetric(18, 10))
        .corner_radius(14)
        .show(ui, |ui| {
            ui.set_min_width(ui.available_width());
            ui.spacing_mut().item_spacing = vec2(8., 8.);
            body(ui);
        });
    ui.add_space(12.);
}

fn divider(ui: &mut Ui) {
    let r = row(ui, 1.);
    line(ui.painter(), r.left_center(), r.right_center());
}

fn switch(ui: &mut Ui, title: &str, hint: &str, value: &mut bool) -> bool {
    let r = row(ui, 48.);
    let response = hit(ui, r, title);
    let changed = response.clicked();
    if changed {
        *value = !*value;
    }
    let t = highlight(ui, response.id, *value, 0.26);
    let p = ui.painter();
    let slider = Rect::from_center_size(r.right_center() - vec2(22., 0.), vec2(42., 23.));
    p.rect_filled(slider, 12, BG_HIGH);
    p.rect_filled(slider, 12, ACCENT.gamma_multiply(t));
    p.circle_filled(
        slider.left_center() + vec2(11.5 + 19. * t, 0.),
        8.,
        if *value { BG_CHROME } else { INK_PRIMARY },
    );
    let width = r.width() - 62.;
    clipped(
        p,
        r.left_center() - vec2(0., 10.),
        width,
        title,
        semibold(14.),
        INK_PRIMARY,
    );
    clipped(
        p,
        r.left_center() + vec2(0., 11.),
        width,
        hint,
        FontId::proportional(12.),
        INK_MUTED,
    );
    changed
}

fn entry(
    ui: &mut Ui,
    app: &FlixisxApp,
    icon: Icon,
    name: &str,
    description: &str,
    action: &str,
) -> bool {
    let r = row(ui, 49.);
    let button_width = if action.is_empty() {
        0.
    } else {
        ui.painter()
            .layout_no_wrap(action.to_owned(), semibold(12.5), INK_PRIMARY)
            .size()
            .x
            + 26.
    };
    let start = r.left_center() + vec2(34., 0.);
    let space = r.width() - button_width - 48.;
    let p = ui.painter();
    app.assets
        .icon(p, icon, r.left_center() + vec2(10., 0.), 19., ACCENT_SOFT);
    clipped(
        p,
        start - vec2(0., 10.),
        space,
        name,
        semibold(14.),
        INK_PRIMARY,
    );
    clipped(
        p,
        start + vec2(0., 11.),
        space,
        description,
        FontId::proportional(12.),
        INK_MUTED,
    );
    ui.interact(
        Rect::from_min_max(r.min, r.max - vec2(button_width, 0.)),
        ui.next_auto_id(),
        Sense::hover(),
    )
    .on_hover_text(format!("{name}\n{description}"));
    ui.skip_ahead_auto_ids(1);
    if action.is_empty() {
        return false;
    }
    let button = Rect::from_center_size(
        r.right_center() - vec2(button_width / 2., 0.),
        vec2(button_width, 32.),
    );
    let destructive = matches!(action, "Sign out" | "Disconnect" | "Clear");
    let res = hit(ui, button, action);
    let p = ui.painter();
    p.rect_filled(button, 8, if res.hovered() { BG_HIGH } else { BG_ELEVATED });
    p.text(
        button.center(),
        Align2::CENTER_CENTER,
        action,
        semibold(12.5),
        if destructive { DANGER } else { INK_PRIMARY },
    );
    res.clicked()
}

impl FlixisxApp {
    pub(super) fn settings_tabs(&mut self, ui: &mut Ui) {
        use Filter::*;
        if let Some(filter) = self.tabs(
            ui,
            self.settings.filter,
            &[
                (All, Icon::Settings, "All"),
                (Accounts, Icon::Artist, "Accounts"),
                (Drive, Icon::Folder, "Drive"),
                (Library, Icon::Library, "Library"),
                (Offline, Icon::Disc, "Offline"),
                (About, Icon::Wave, "About"),
            ],
        ) {
            self.settings.filter = filter;
            self.search.clear();
        }
    }

    pub(super) fn render_settings(&mut self, ui: &mut Ui) {
        let mut settings = std::mem::take(&mut self.settings);
        settings.show(self, ui);
        if self.config.token.is_some() {
            self.settings = settings;
        }
    }
}

impl Settings {
    pub(super) fn refresh(&mut self) {
        self.account = Load::Idle;
        self.drives = Load::Idle;
        self.disk = Load::Idle;
        self.dialog = None;
    }

    fn show(&mut self, app: &mut FlixisxApp, ui: &mut Ui) {
        let filter = self.filter;
        let q = app.search.trim().to_lowercase();
        let matches = |kind, words: &str| {
            (filter == Filter::All || filter == kind) && words.to_lowercase().contains(&q)
        };
        let accounts = (matches!(filter, Filter::All | Filter::Accounts) && matches!(&self.account,Load::Ready((Some(name),_)) if name.to_lowercase().contains(&q))) || matches(Filter::Accounts, &format!("accounts connected services profile sign out youtube music liked songs disconnect {}", app.config.email.as_deref().unwrap_or_default()));
        let drive = (matches!(filter, Filter::All | Filter::Drive) && matches!(&self.drives, Load::Ready(drives) if drives.iter().any(|d|d.label().to_lowercase().contains(&q)))) || matches(Filter::Drive, "google drive storage add account folders refresh sync upload uploads enabled reconnect videos disconnect quota");
        let library = matches(Filter::Library, "library media upload music songs videos playlists total size automatic sync refresh clear thumbnail cache artwork playback skip interval proxy mpv");
        let offline = matches(Filter::Offline, "offline downloads mode full library selective pin playlists folders wifi wi-fi only device storage clear cache");
        let about = matches(
            Filter::About,
            &format!(
                "updates about check version server connection app info flixisx build {}",
                app.config.server_url
            ),
        );
        vertical_scroll()
            .id_salt(("settings", filter, &q))
            .auto_shrink([false, false])
            .show(ui, |ui| {
                ui.set_max_width(ui.available_width().min(900.));
                let api = app.api.clone();
                let account = if accounts || about {
                    self.account
                        .show(ui, app, async move {
                            let now = Instant::now();
                            let linked = api.youtube_account().await?;
                            Ok((linked, now.elapsed().as_millis()))
                        })
                        .cloned()
                } else {
                    None
                };
                if accounts {
                    card(ui, "Account & connected services", |ui| {
                        let email = app.config.email.as_deref().unwrap_or("Signed in");
                        if entry(
                            ui,
                            app,
                            Icon::Artist,
                            email,
                            "Private cloud library",
                            "Sign out",
                        ) {
                            self.dialog = Some(Dialog::SignOut);
                        }
                        divider(ui);
                        let linked = account.as_ref().and_then(|(name, _)| name.as_deref());
                        let connected = linked.is_some()
                            || (account.is_none()
                                && app.taste.as_ref().is_some_and(|t| t.youtube_connected));
                        let label = if connected {
                            format!("YouTube · {}", linked.unwrap_or("Connected"))
                        } else {
                            "YouTube Music".into()
                        };
                        if entry(
                            ui,
                            app,
                            Icon::Youtube,
                            &label,
                            "Sync liked songs and music preferences",
                            if connected { "Disconnect" } else { "Connect" },
                        ) {
                            self.dialog = Some(if connected {
                                Dialog::UnlinkYoutube
                            } else {
                                Dialog::Pair("YouTube")
                            });
                        }
                    });
                }
                if drive {
                    self.drive_card(ui, app);
                }
                if library {
                    self.library(ui, app);
                }
                if offline {
                    self.downloads(ui, app);
                }
                if about {
                    self.about(ui, app, account.map(|(_, ms)| ms));
                }
                if !(accounts || drive || library || offline || about) {
                    ui.add_space(32.);
                    ui.label("No settings match this search.");
                }
                ui.add_space(24.);
            });
        self.show_dialog(ui.ctx(), app);
    }

    fn library(&mut self, ui: &mut Ui, app: &mut FlixisxApp) {
        card(ui, "Library & media", |ui| {
            let videos = app.tracks.iter().filter(|t| t.is_video()).count();
            let songs = app.tracks.len() - videos;
            let stats = row(ui, 64.);
            let w = stats.width() / 4.;
            for (i, (name, value)) in [
                ("Songs", songs.to_string()),
                ("Playlists", app.playlists.len().to_string()),
                ("Videos", videos.to_string()),
                (
                    "Total size",
                    format_size(app.tracks.iter().map(|t| t.size).sum()),
                ),
            ]
            .into_iter()
            .enumerate()
            {
                let at = stats.left_center() + vec2(w * (i as f32 + 0.5), 0.);
                let p = ui.painter();
                if i > 0 {
                    line(p, at - vec2(w / 2., 18.), at - vec2(w / 2., -18.));
                }
                p.text(
                    at - vec2(0., 10.),
                    Align2::CENTER_CENTER,
                    value,
                    display_font(if w < 120. { 14. } else { 18. }),
                    if i == 3 { ACCENT_SOFT } else { INK_PRIMARY },
                );
                p.text(
                    at + vec2(0., 13.),
                    Align2::CENTER_CENTER,
                    name,
                    FontId::proportional(12.),
                    INK_MUTED,
                );
            }
            divider(ui);
            if entry(
                ui,
                app,
                Icon::Upload,
                "Upload media",
                "Add local music or videos to your cloud library",
                "Upload",
            ) {
                self.dialog = Some(Dialog::Upload);
            }
            entry(
                ui,
                app,
                Icon::Refresh,
                "Automatic library sync",
                if app.library_offline {
                    "Offline · Flixisx will reconnect automatically"
                } else if app.loading {
                    "Syncing your library…"
                } else {
                    "Checks for changes in the background every 5 minutes"
                },
                "",
            );
            if entry(
                ui,
                app,
                Icon::Disc,
                "Clear thumbnail cache",
                &format!(
                    "{} of artwork and video thumbnails in memory",
                    format_size(app.covers.bytes())
                ),
                "Clear",
            ) {
                self.dialog = Some(Dialog::ClearArt);
            }
        });
        card(ui, "Playback", |ui| {
            ui.horizontal_wrapped(|ui| {
                ui.label(RichText::new("Skip interval").font(semibold(14.)));
                for seconds in [5, 10, 15] {
                    if ui
                        .selectable_value(
                            &mut app.config.skip_seconds,
                            seconds,
                            format!("{seconds}s"),
                        )
                        .changed()
                    {
                        app.save_config();
                    }
                }
            });
            ui.label(
                RichText::new("Jump back or forward during music and video playback")
                    .color(INK_MUTED),
            );
            divider(ui);
            if switch(
                ui,
                "Server fallback for Drive videos",
                "Use the Flixisx server if direct playback fails",
                &mut app.config.allow_video_proxy,
            ) {
                app.save_config();
            }
            let audio = if app.mpv_available {
                "mpv installed"
            } else {
                "Install mpv for audio playback"
            };
            let video = if crate::embedded::Movie::available() {
                "Embedded video ready"
            } else {
                "Install libmpv 2 for video playback"
            };
            ui.label(RichText::new(format!("{audio}   ·   {video}")).color(INK_MUTED));
        });
    }

    fn downloads(&mut self, ui: &mut Ui, app: &mut FlixisxApp) {
        card(ui, "Offline & downloads", |ui| {
            let estimate = format_size(
                app.tracks
                    .iter()
                    .filter(|t| !t.is_video() && t.youtube_id().is_none())
                    .map(|t| t.size)
                    .sum(),
            );
            let prefs = &mut app.offline.prefs;
            ui.label(RichText::new("Offline mode").font(semibold(14.)));
            let mut changed = false;
            let options = row(ui, 72.);
            let width = (options.width() - 20.) / 3.;
            for (index, (mode, label, detail)) in [
                (Mode::Off, "Off", "Stream on demand".to_owned()),
                (
                    Mode::Selective,
                    "Selective",
                    "Folders and playlists".to_owned(),
                ),
                (
                    Mode::Full,
                    "Full library",
                    format!("All uploads · {estimate}"),
                ),
            ]
            .into_iter()
            .enumerate()
            {
                let rect = Rect::from_min_size(
                    options.min + vec2(index as f32 * (width + 10.), 0.),
                    vec2(width, 72.),
                );
                let res = hit(ui, rect, label).on_hover_text(&detail);
                if res.clicked() && prefs.mode != mode {
                    prefs.mode = mode;
                    changed = true;
                }
                let selected = prefs.mode == mode;
                let t = highlight(ui, res.id, selected, 0.25);
                let p = ui.painter();
                p.rect_filled(rect, 10, if res.hovered() { BG_HIGH } else { BG_ELEVATED });
                p.rect_filled(rect, 10, ACCENT.gamma_multiply(t * 0.1));
                let color = if selected { ACCENT_SOFT } else { INK_MUTED };
                p.rect_stroke(
                    rect,
                    10,
                    Stroke::new(1_f32, if selected { color } else { BORDER }),
                    StrokeKind::Inside,
                );
                let center = rect.right_top() + vec2(-22., 23.);
                p.circle_stroke(center, 7., Stroke::new(1.5_f32, color));
                p.circle_filled(center, 4. * t, ACCENT);
                clipped(
                    p,
                    rect.left_top() + vec2(14., 23.),
                    width - 55.,
                    label,
                    semibold(14.),
                    if selected { color } else { INK_PRIMARY },
                );
                clipped(
                    p,
                    rect.left_top() + vec2(14., 48.),
                    width - 24.,
                    &detail,
                    FontId::proportional(12.),
                    INK_SOFT,
                );
            }
            if prefs.mode == Mode::Selective {
                ui.label(RichText::new("Keep these songs offline").font(semibold(13.)));
                ui.visuals_mut().widgets.inactive.bg_stroke = Stroke::new(1.0_f32, INK_MUTED);
                vertical_scroll()
                    .id_salt("download-pins")
                    .max_height(160.)
                    .show(ui, |ui| {
                        for (id, label, playlist) in app
                            .folders
                            .iter()
                            .filter(|f| f.kind.as_deref() != Some("video"))
                            .map(|f| (&f.id, &f.name, false))
                            .chain(app.playlists.iter().map(|p| (&p.id, &p.name, true)))
                        {
                            let pins = if playlist {
                                &mut prefs.playlists
                            } else {
                                &mut prefs.folders
                            };
                            let mut pinned = pins.contains(id);
                            let kind = if playlist { "Playlist" } else { "Folder" };
                            if ui
                                .checkbox(&mut pinned, format!("{kind} · {label}"))
                                .changed()
                            {
                                if pinned {
                                    pins.insert(id.clone());
                                } else {
                                    pins.remove(id);
                                }
                                changed = true;
                            }
                        }
                        if app.playlists.is_empty()
                            && !app
                                .folders
                                .iter()
                                .any(|f| f.kind.as_deref() != Some("video"))
                        {
                            ui.label("Create a music folder or playlist to pin songs.");
                        }
                    });
            }
            divider(ui);
            changed |= switch(
                ui,
                "Wi-Fi only",
                "Pause downloads when Wi-Fi is unavailable",
                &mut prefs.wifi_only,
            );
            if changed {
                app.sync_downloads(true);
            }
            if !app.offline.status.is_empty() {
                ui.horizontal_wrapped(|ui| {
                    ui.label(RichText::new(&app.offline.status).color(INK_MUTED));
                    if app.offline.failed > 0 && ui.button("Retry").clicked() {
                        app.sync_downloads(false);
                    }
                });
            }
            divider(ui);
            let usage = format_size(app.offline.bytes());
            let n = count(app.offline.saved.len() as u64, "song");
            ui.label(RichText::new("Device storage").font(semibold(14.)));
            if let Some(&(total, free)) = self.disk.show(ui, app, services::disk_space()) {
                let used = 1. - free as f32 / total.max(1) as f32;
                ui.add(egui::ProgressBar::new(used).fill(ACCENT).desired_height(6.));
                ui.label(
                    RichText::new(format!(
                        "{} available of {}",
                        format_size(free),
                        format_size(total)
                    ))
                    .color(INK_MUTED),
                );
            }
            if entry(
                ui,
                app,
                Icon::Trash,
                "Clear offline cache",
                &format!("{n} · {usage} on this device"),
                "Clear",
            ) {
                self.dialog = Some(Dialog::ClearOffline);
            }
        });
    }
}
