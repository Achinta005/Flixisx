use super::*;

pub(in crate::app) enum UploadEvent {
    Progress {
        index: usize,
        sent: u64,
        size: u64,
        at: Instant,
    },
    Finished(usize, Result<(), String>),
}

struct File {
    path: PathBuf,
    name: String,
    size: u64,
    sent: u64,
    error: Option<String>,
}

impl File {
    fn new(path: PathBuf) -> Self {
        Self {
            name: path
                .file_name()
                .unwrap_or_default()
                .to_string_lossy()
                .into_owned(),
            size: path.metadata().map_or(0, |m| m.len()),
            path,
            sent: 0,
            error: None,
        }
    }

    fn details(&self) -> String {
        let ext = self
            .path
            .extension()
            .unwrap_or_default()
            .to_string_lossy()
            .to_uppercase();
        if self.size > 0 {
            format!("{ext}   ·   {}", format_size(self.size))
        } else {
            ext
        }
    }
}

pub(in crate::app) struct Upload {
    mode: AppMode,
    files: Vec<File>,
    drive: DrivePicker,
    category: Option<String>,
    pub(in crate::app) folder: Option<String>,
    folder_name: String,
    job: Option<tokio::task::JoinHandle<()>>,
    minimized: bool,
    index: usize,
    rate: Rate,
    shown: f32,
}

impl Drop for Upload {
    fn drop(&mut self) {
        if let Some(job) = &self.job {
            job.abort();
        }
    }
}

#[derive(Default)]
struct Rate {
    sample: Option<Instant>,
    bytes: u64,
    per_second: f64,
}

impl Rate {
    // Average acknowledged bytes over time, not frame updates or file counts.
    fn record(&mut self, at: Instant, delta: u64) {
        self.bytes += delta;
        let elapsed = at
            .duration_since(*self.sample.get_or_insert(at))
            .as_secs_f64();
        if elapsed >= 0.75 {
            let speed = self.bytes as f64 / elapsed;
            self.per_second = if self.per_second > 0. {
                0.65 * self.per_second + 0.35 * speed
            } else {
                speed
            };
            self.sample = Some(at);
            self.bytes = 0;
        }
    }
}

impl Upload {
    pub(in crate::app) fn new(
        mode: AppMode,
        paths: Vec<PathBuf>,
        selected: Option<&Folder>,
    ) -> Self {
        let name = selected.map(|f| f.name.clone()).unwrap_or_default();
        Self {
            mode,
            files: paths.into_iter().map(File::new).collect(),
            drive: Default::default(),
            category: selected
                .filter(|_| mode == AppMode::Movies)
                .map(|f| f.id.clone()),
            folder: selected.map(|f| f.id.clone()),
            folder_name: name,
            job: None,
            minimized: false,
            index: 0,
            rate: Rate::default(),
            shown: 0.,
        }
    }

    pub(in crate::app) fn show_details(&mut self) {
        self.minimized = false;
    }

    fn start(&mut self, app: &FlixisxApp) {
        let api = app.api.clone();
        let tx = app.tx.clone();
        let destination = self
            .drive
            .destination()
            .map(|(drive, folder)| (drive.to_owned(), folder.to_owned()));
        let category = self.category.clone();
        let folder = self.folder.clone();
        let mode = self.mode;
        let paths: Vec<_> = self
            .files
            .iter_mut()
            .map(|f| {
                f.error = None;
                f.sent = 0;
                f.path.clone()
            })
            .collect();
        self.index = 0;
        self.shown = 0.;
        self.rate = Rate::default();
        self.rate.record(Instant::now(), 0);
        self.job = Some(app.rt.spawn(async move {
            for (index, path) in paths.into_iter().enumerate() {
                let report = |sent, size| {
                    let _ = tx.send(AppEvent::Upload(UploadEvent::Progress {
                        index,
                        sent,
                        size,
                        at: Instant::now(),
                    }));
                };
                let result = match (mode, destination.as_ref(), folder.as_deref()) {
                    (AppMode::Movies, Some((drive, physical_folder)), _) => {
                        api.upload_video(drive, physical_folder, category.as_deref(), &path, report)
                            .await
                    }
                    (AppMode::Music, _, Some(id)) => api.upload_song(id, &path, report).await,
                    _ => Err(anyhow::anyhow!("Select an upload destination.")),
                };
                if tx
                    .send(AppEvent::Upload(UploadEvent::Finished(
                        index,
                        result.map_err(|e| e.to_string()),
                    )))
                    .is_err()
                {
                    break;
                }
            }
        }));
    }

    fn totals(&self) -> (u64, u64) {
        self.files
            .iter()
            .fold((0, 0), |(done, total), f| (done + f.sent, total + f.size))
    }

    fn fraction(&self) -> f32 {
        let (done, total) = self.totals();
        if total == 0 {
            0.
        } else {
            (done as f64 / total as f64).clamp(0., 1.) as f32
        }
    }

    fn retrying(&self) -> bool {
        self.job.is_none() && self.files.iter().any(|f| f.error.is_some())
    }
}

impl FlixisxApp {
    pub(in crate::app) fn upload_modal_visible(&self) -> bool {
        self.upload.as_ref().is_some_and(|u| !u.minimized)
    }

    pub(in crate::app) fn upload_event(&mut self, update: UploadEvent) {
        let Some(upload) = &mut self.upload else {
            return;
        };
        match update {
            UploadEvent::Progress {
                index,
                sent,
                size,
                at,
            } => {
                let file = &mut upload.files[index];
                upload.rate.record(at, sent.saturating_sub(file.sent));
                file.sent = sent.min(size);
                file.size = size;
            }
            UploadEvent::Finished(index, result) => {
                let file = &mut upload.files[index];
                match result {
                    Ok(()) => file.sent = file.size,
                    Err(error) => file.error = Some(error),
                }
                upload.index += 1;
                if upload.index < upload.files.len() {
                    return;
                }
                upload.job = None;
                let total = upload.files.len();
                upload.files.retain(|file| file.error.is_some());
                let succeeded = total - upload.files.len();
                upload.index = 0;
                let mode = upload.mode;
                let folder = upload.folder.clone();
                let stay = !upload.minimized && self.mode == mode && self.editor.is_none();
                if upload.files.is_empty() {
                    self.upload = None;
                }
                if succeeded > 0 {
                    if stay && mode == AppMode::Music {
                        if self.tab != NavTab::Manage {
                            self.navigate(NavTab::Library);
                            self.library_view = LibraryView::Folders;
                        }
                        self.selected_folder = folder;
                        self.search.clear();
                    } else if stay && self.tab != NavTab::Manage {
                        self.navigate(NavTab::Manage);
                    }
                    let noun = if mode == AppMode::Music {
                        "song"
                    } else {
                        "video"
                    };
                    self.notice = Some((
                        format!("Uploaded {}", count(succeeded as u64, noun)),
                        Instant::now(),
                    ));
                    self.refresh_library();
                }
            }
        }
    }

    pub(in crate::app) fn render_upload(&mut self, ctx: &egui::Context) {
        let Some(mut upload) = self.upload.take() else {
            return;
        };
        let keep = upload.show(ctx, self);
        if keep {
            self.upload = Some(upload);
        }
    }
}

fn surface(ui: &mut Ui, inner: impl FnOnce(&mut Ui)) {
    Frame::new()
        .fill(BG_ELEVATED)
        .stroke(Stroke::new(1_f32, white(17)))
        .corner_radius(14)
        .inner_margin(Margin::symmetric(15, 12))
        .show(ui, |ui| {
            ui.set_min_width(ui.available_width());
            inner(ui);
        });
}

fn eta(seconds: f64) -> String {
    let secs = seconds.ceil() as u64;
    if secs >= 3600 {
        format!("{}h {}m left", secs / 3600, secs % 3600 / 60)
    } else if secs >= 60 {
        format!("{}m {}s left", secs / 60, secs % 60)
    } else {
        format!("{}s left", secs.max(1))
    }
}

impl Upload {
    fn show(&mut self, ctx: &egui::Context, app: &FlixisxApp) -> bool {
        let busy = self.job.is_some();
        if busy {
            let dt = ctx.input(|i| i.stable_dt.min(0.1));
            let diff = self.fraction() - self.shown;
            self.shown += diff * (1. - (-10. * dt).exp());
            if diff.abs() < 0.0001 {
                self.shown = self.fraction();
            }
            ctx.request_repaint_after(Duration::from_millis(if self.minimized { 90 } else { 33 }));
        }
        if self.minimized {
            self.compact(ctx, app);
            return true;
        }

        let mut cancel = false;
        let mut submit = false;
        let id = egui::Id::new(("upload", busy));
        let modal = egui::Modal::new(id)
            .frame(
                Frame::new()
                    .fill(BG_SURFACE)
                    .corner_radius(21)
                    .inner_margin(Margin::same(26))
                    .shadow(egui::epaint::Shadow {
                        offset: [0, 16],
                        blur: 50,
                        spread: 1,
                        color: Color32::from_black_alpha(92),
                    })
                    .stroke(Stroke::new(1_f32, white(29))),
            )
            .backdrop_color(Color32::from_black_alpha(166))
            .show(ctx, |ui| {
                ui.set_width(490.);
                ui.spacing_mut().item_spacing = vec2(8., 8.);
                cancel = self.heading(ui, app);
                ui.add_space(6.);
                if busy {
                    self.progress(ui, app);
                } else {
                    let review_height = (ctx.screen_rect().height() - 174.).max(120.);
                    let valid = vertical_scroll()
                        .id_salt("upload-review")
                        .max_height(review_height)
                        .show(ui, |ui| self.review(ui, app))
                        .inner;
                    ui.add_space(5.);
                    let footer = row(ui, 40.);
                    let primary = Rect::from_center_size(
                        footer.right_center() - vec2(75., 0.),
                        vec2(150., 40.),
                    );
                    let dismiss = Rect::from_center_size(
                        primary.left_center() - vec2(56., 0.),
                        vec2(88., 38.),
                    );
                    let res = hit(ui, dismiss, "Cancel");
                    if res.hovered() {
                        ui.painter().rect_filled(dismiss, 19, BG_HIGH);
                    }
                    ui.painter().text(
                        dismiss.center(),
                        Align2::CENTER_CENTER,
                        "Cancel",
                        semibold(14.),
                        INK_SOFT,
                    );
                    cancel |= res.clicked();
                    let (icon, cta) = if self.retrying() {
                        (Icon::Refresh, "Retry upload")
                    } else {
                        (Icon::Upload, "Upload")
                    };
                    ui.add_enabled_ui(valid, |ui| {
                        submit = app.action(ui, primary, icon, cta, true);
                    });
                }
            });
        if busy {
            self.minimized |= modal.should_close();
        } else if cancel || modal.should_close() {
            return false;
        } else if submit {
            self.start(app);
        }
        true
    }

    fn heading(&self, ui: &mut Ui, app: &FlixisxApp) -> bool {
        let r = row(ui, 54.);
        let busy = self.job.is_some();
        let retry = self.retrying();
        let p = ui.painter();
        let c = r.left_center() + vec2(26., 0.);
        let accent = if retry { DANGER } else { ACCENT };
        p.circle_filled(c, 24., accent.gamma_multiply(0.13));
        let time = ui.input(|i| i.time) as f32;
        let lift = if busy { 1.8 * (time * 4.).sin() } else { 0. };
        app.assets.icon(
            p,
            if retry { Icon::Refresh } else { Icon::Upload },
            c - vec2(0., lift),
            23.,
            accent,
        );
        if busy {
            let angle = std::f32::consts::TAU * self.shown;
            p.circle_stroke(c, 25., Stroke::new(2_f32, white(20)));
            let points = (0..=64)
                .map(|i| {
                    c + Vec2::angled(-std::f32::consts::FRAC_PI_2 + angle * i as f32 / 64.) * 25.
                })
                .collect();
            p.add(egui::Shape::line(points, Stroke::new(2.3_f32, ACCENT)));
        }
        let n = self.files.len();
        let title = if retry {
            "Upload interrupted"
        } else {
            match (busy, self.mode, n) {
                (true, AppMode::Music, 1) => "Uploading song",
                (true, AppMode::Movies, 1) => "Uploading video",
                (true, AppMode::Music, _) => "Uploading songs",
                (true, AppMode::Movies, _) => "Uploading videos",
                (false, AppMode::Music, _) => "Upload music",
                (false, AppMode::Movies, _) => "Upload videos",
            }
        };
        let at = c + vec2(42., 0.);
        text(p, at - vec2(0., 12.), title, display_font(23.), INK_PRIMARY);
        let total = self.totals().1;
        let detail = if busy {
            let prefix = if n > 1 {
                format!("File {} of {n}   ·   ", self.index + 1)
            } else {
                String::new()
            };
            if self.mode == AppMode::Movies {
                format!("{prefix}Google Drive")
            } else {
                format!("{prefix}Music library")
            }
        } else if retry {
            format!("{} left to retry", count(n as u64, "file"))
        } else if total > 0 {
            format!(
                "{} selected   ·   {}",
                count(n as u64, "file"),
                format_size(total)
            )
        } else {
            format!("{} selected", count(n as u64, "file"))
        };
        clipped(
            p,
            at + vec2(0., 15.),
            r.width() - 110.,
            &detail,
            FontId::proportional(13.),
            INK_MUTED,
        );
        if busy {
            false
        } else {
            app.icon_button(
                ui,
                r.right_center() - vec2(12., 0.),
                Icon::Close,
                "Close",
                INK_MUTED,
            )
            .clicked()
        }
    }

    fn review(&mut self, ui: &mut Ui, app: &FlixisxApp) -> bool {
        let valid = if self.mode == AppMode::Movies {
            let total = self.totals().1;
            self.drive.show(ui, app, &mut self.category, total)
        } else {
            ui.label(
                RichText::new("Music folder")
                    .font(semibold(13.))
                    .color(INK_SOFT),
            );
            let folders = || {
                app.folders
                    .iter()
                    .filter(|f| f.kind.as_deref() != Some("video"))
            };
            let picked = folders().find(|f| Some(&f.id) == self.folder.as_ref());
            selector(
                ui,
                "upload-folder",
                picked.map_or("Choose folder", |f| &f.name),
                |ui| {
                    for folder in folders() {
                        ui.selectable_value(
                            &mut self.folder,
                            Some(folder.id.clone()),
                            &folder.name,
                        )
                        .on_hover_text(&folder.name);
                    }
                },
            );
            let choice = folders().find(|f| Some(&f.id) == self.folder.as_ref());
            if let Some(folder) = choice {
                self.folder_name.clone_from(&folder.name);
            }
            choice.is_some()
        };
        ui.add_space(5.);
        let label = if self.retrying() {
            "Failed files"
        } else {
            "Selected files"
        };
        ui.label(RichText::new(label).font(semibold(13.)).color(INK_SOFT));
        let mut remove = None;
        surface(ui, |ui| {
            let height = (ui.ctx().screen_rect().height() - 472.).clamp(74., 182.);
            ui.spacing_mut().item_spacing.y = 0.;
            vertical_scroll()
                .id_salt("selected-files")
                .max_height(height)
                .show_rows(ui, 56., self.files.len(), |ui, range| {
                    for i in range {
                        let file = &self.files[i];
                        let r = row(ui, 56.);
                        if i > 0 {
                            line(ui.painter(), r.left_top(), r.right_top());
                        }
                        let can_remove = self.files.len() > 1;
                        self.file_row(ui, app, file, r, if can_remove { 42. } else { 0. });
                        if can_remove
                            && app
                                .icon_button(
                                    ui,
                                    r.right_center() - vec2(14., 0.),
                                    Icon::Close,
                                    "Remove from upload",
                                    INK_MUTED,
                                )
                                .clicked()
                        {
                            remove = Some(i);
                        }
                    }
                });
        });
        if let Some(i) = remove {
            self.files.remove(i);
        }
        valid
    }

    fn file_row(&self, ui: &mut Ui, app: &FlixisxApp, file: &File, r: Rect, reserve: f32) {
        let p = ui.painter();
        let icon = r.left_center() + vec2(21., 0.);
        p.rect_filled(
            Rect::from_center_size(icon, Vec2::splat(42.)),
            10,
            white(14),
        );
        app.assets.icon(
            p,
            if self.mode == AppMode::Music {
                Icon::Music
            } else {
                Icon::Movie
            },
            icon,
            21.,
            ACCENT_SOFT,
        );
        let a = icon + vec2(34., 0.);
        let w = r.width() - reserve - 55.;
        clipped(
            p,
            a - vec2(0., 10.),
            w,
            &file.name,
            semibold(14.),
            INK_PRIMARY,
        );
        let details = file.details();
        clipped(
            p,
            a + vec2(0., 12.),
            w,
            file.error.as_deref().unwrap_or(&details),
            FontId::proportional(12.5),
            if file.error.is_some() {
                DANGER
            } else {
                INK_MUTED
            },
        );
        let tip = if let Some(error) = &file.error {
            format!("{}\n{error}", file.name)
        } else {
            file.name.clone()
        };
        ui.interact(
            Rect::from_min_max(r.min, r.max - vec2(reserve, 0.)),
            ui.id().with(&file.path),
            Sense::hover(),
        )
        .on_hover_text(tip);
    }

    fn bar(&self, ui: &mut Ui, r: Rect) {
        let p = ui.painter();
        let radius = r.height() * 0.5;
        p.rect_filled(r, radius, BG_CHROME);
        if self.shown > 0. {
            let fill = Rect::from_min_size(
                r.min,
                vec2((r.width() * self.shown).max(r.height()), r.height()),
            );
            p.rect_filled(fill, radius, ACCENT);
            let t = ui.input(|i| i.time) as f32;
            let tip = fill.right_center() - vec2(radius, 0.);
            p.circle_filled(
                tip,
                radius * 2.1,
                ACCENT.gamma_multiply(0.10 + 0.05 * (t * 4.).sin()),
            );
            p.circle_filled(tip, radius, ACCENT_SOFT);
        }
    }

    fn progress(&mut self, ui: &mut Ui, app: &FlixisxApp) {
        let active = &self.files[self.index];
        surface(ui, |ui| {
            let r = row(ui, 54.);
            self.file_row(ui, app, active, r, 92.);
            ui.painter().text(
                r.right_center(),
                Align2::RIGHT_CENTER,
                format!("{:.0}%", self.shown * 100.),
                display_font(26.),
                ACCENT_SOFT,
            );
            ui.add_space(1.);
            let rail = row(ui, 8.);
            self.bar(ui, rail);
            let stats = row(ui, 24.);
            let (done, total) = self.totals();
            let left = if total == 0 {
                "Connecting…".to_owned()
            } else {
                format!("{} of {}", format_size(done), format_size(total))
            };
            text(
                ui.painter(),
                stats.left_center(),
                &left,
                semibold(12.5),
                INK_SOFT,
            );
            let rate = self.rate.per_second;
            let stale = self
                .rate
                .sample
                .is_some_and(|at| at.elapsed() > Duration::from_secs(10));
            let detail = if active.sent == active.size && active.size > 0 {
                "Finalizing…".into()
            } else if rate > 0. && !stale {
                let mut label = format!("{}/s", format_size(rate as u64));
                if total > done && !self.files.iter().any(|f| f.error.is_some()) {
                    label.push_str(&format!("   ·   {}", eta((total - done) as f64 / rate)));
                }
                label
            } else if done == 0 && !stale {
                "Starting upload…".into()
            } else {
                "Uploading…".into()
            };
            ui.painter().text(
                stats.right_center(),
                Align2::RIGHT_CENTER,
                detail,
                FontId::proportional(12.5),
                INK_SOFT,
            );
        });
        if self.files.len() > 1 {
            let queue = row(ui, 24.);
            text(
                ui.painter(),
                queue.left_center(),
                "Other files",
                semibold(13.),
                INK_SOFT,
            );
            // Keep the current filename in the progress panel only.
            ui.scope(|ui| {
                ui.spacing_mut().item_spacing.y = 0.;
                vertical_scroll()
                    .id_salt("pending-files")
                    .max_height(110.)
                    .show_rows(ui, 36., self.files.len() - 1, |ui, rows| {
                        for row_index in rows {
                            let i = if row_index < self.index {
                                row_index
                            } else {
                                row_index + 1
                            };
                            let file = &self.files[i];
                            let r = row(ui, 36.);
                            let (label, tint) = if file.error.is_some() {
                                ("Failed", DANGER)
                            } else if i < self.index {
                                ("Uploaded", SUCCESS)
                            } else {
                                ("Waiting", INK_MUTED)
                            };
                            ui.painter()
                                .circle_filled(r.left_center() + vec2(5., 0.), 3., tint);
                            clipped(
                                ui.painter(),
                                r.left_center() + vec2(18., 0.),
                                r.width() - 100.,
                                &file.name,
                                FontId::proportional(13.),
                                INK_SOFT,
                            );
                            ui.painter().text(
                                r.right_center(),
                                Align2::RIGHT_CENTER,
                                label,
                                semibold(12.),
                                tint,
                            );
                        }
                    });
            });
        }
        ui.add_space(3.);
        let footer = row(ui, 38.);
        let path = self
            .drive
            .destination_label()
            .unwrap_or_else(|| self.folder_name.clone());
        app.assets.icon(
            ui.painter(),
            Icon::Folder,
            footer.left_center() + vec2(10., 0.),
            18.,
            INK_MUTED,
        );
        clipped(
            ui.painter(),
            footer.left_center() + vec2(28., 0.),
            footer.width() - 150.,
            &path,
            semibold(13.),
            INK_SOFT,
        );
        ui.interact(
            Rect::from_min_max(footer.min, footer.max - vec2(116., 0.)),
            ui.id().with("destination"),
            Sense::hover(),
        )
        .on_hover_text(path);
        let mini = Rect::from_center_size(footer.right_center() - vec2(55., 0.), vec2(110., 35.));
        let response =
            hit(ui, mini, "Minimize upload").on_hover_text("Keep uploading while you browse");
        let p = ui.painter();
        p.rect_filled(
            mini,
            10,
            if response.hovered() {
                BG_HIGH
            } else {
                BG_ELEVATED
            },
        );
        let c = mini.left_center() + vec2(20., 0.);
        p.line_segment(
            [c - vec2(5., 0.), c + vec2(5., 0.)],
            Stroke::new(1.5_f32, INK_SOFT),
        );
        text(p, c + vec2(14., 0.), "Minimize", semibold(13.), INK_PRIMARY);
        self.minimized = response.clicked();
    }

    fn compact(&mut self, ctx: &egui::Context, app: &FlixisxApp) {
        let y = if app.current_track.is_some() || app.resolving {
            112.
        } else {
            22.
        };
        egui::Area::new("compact-upload".into())
            .anchor(Align2::RIGHT_BOTTOM, vec2(-24., -y))
            .movable(false)
            .order(egui::Order::Middle)
            .show(ctx, |ui| {
                let (_, r) = ui.allocate_space(vec2(326., 86.));
                let response = hit(ui, r, "Show upload details");
                let p = ui.painter();
                p.rect_filled(
                    r,
                    15,
                    if response.hovered() {
                        BG_HIGH
                    } else {
                        BG_ELEVATED
                    },
                );
                p.rect_stroke(r, 15, Stroke::new(1_f32, white(38)), StrokeKind::Inside);
                let at = r.left_top() + vec2(19., 23.);
                let failed = self.retrying();
                let title = if failed {
                    format!(
                        "{} failed · Retry",
                        count(self.files.len() as u64, "upload")
                    )
                } else {
                    format!("Uploading   ·   {:.0}%", self.shown * 100.)
                };
                app.assets.icon(
                    p,
                    if failed { Icon::Refresh } else { Icon::Upload },
                    at + vec2(7., 0.),
                    16.,
                    if failed { DANGER } else { ACCENT },
                );
                text(p, at + vec2(25., 0.), &title, semibold(14.), INK_PRIMARY);
                app.assets.icon(
                    p,
                    Icon::Expand,
                    r.right_top() + vec2(-24., 24.),
                    16.,
                    INK_SOFT,
                );
                clipped(
                    p,
                    at + vec2(0., 23.),
                    r.width() - 36.,
                    &self.files[self.index].name,
                    FontId::proportional(12.),
                    INK_SOFT,
                );
                if !failed {
                    self.bar(
                        ui,
                        Rect::from_min_size(at + vec2(0., 42.), vec2(r.width() - 38., 5.)),
                    );
                }
                if response.clicked() {
                    self.minimized = false;
                }
            });
    }
}
