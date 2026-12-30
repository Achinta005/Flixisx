mod dialog;
pub(super) use dialog::{Upload, UploadEvent};

use super::*;
use crate::api::{Drive, DriveFolder};
use std::future::Future;

// Requests live with the dialog. Closing it or changing the destination drops
// the receiver so late replies cannot populate another account or category.
#[derive(Default)]
pub(super) enum Load<T> {
    #[default]
    Idle,
    Waiting(Receiver<Result<T, String>>),
    Ready(T),
    Failed(String),
}

impl<T: Send + 'static> Load<T> {
    pub(super) fn show(
        &mut self,
        ui: &mut Ui,
        app: &FlixisxApp,
        fetch: impl Future<Output = anyhow::Result<T>> + Send + 'static,
    ) -> Option<&T> {
        if matches!(self, Self::Idle) {
            let (tx, rx) = mpsc::channel();
            let ctx = ui.ctx().clone();
            app.rt.spawn(async move {
                let _ = tx.send(fetch.await.map_err(|e| e.to_string()));
                ctx.request_repaint();
            });
            *self = Self::Waiting(rx);
        }
        if let Self::Waiting(rx) = self {
            match rx.try_recv() {
                Ok(Ok(data)) => *self = Self::Ready(data),
                Ok(Err(message)) => *self = Self::Failed(message),
                Err(mpsc::TryRecvError::Disconnected) => {
                    *self = Self::Failed("Drive request interrupted.".into())
                }
                Err(mpsc::TryRecvError::Empty) => {
                    ui.spinner();
                }
            }
        }
        match self {
            Self::Ready(data) => Some(data),
            Self::Failed(message) => {
                ui.label(RichText::new(message.as_str()).color(INK_SOFT));
                if ui.button("Try again").clicked() {
                    *self = Self::Idle;
                    ui.ctx().request_repaint();
                }
                None
            }
            _ => None,
        }
    }
}

fn selector(ui: &mut Ui, id: &str, selected: &str, options: impl FnOnce(&mut Ui)) {
    ui.scope(|ui| {
        ui.spacing_mut().button_padding = vec2(14., 12.);
        ui.spacing_mut().icon_spacing = 10.;
        ui.visuals_mut().widgets.inactive.bg_stroke = Stroke::new(1_f32, white(22));
        ui.visuals_mut().widgets.hovered.bg_stroke =
            Stroke::new(1_f32, ACCENT_SOFT.gamma_multiply(0.65));
        egui::ComboBox::from_id_salt(id)
            .width(ui.available_width())
            .height(168.)
            .icon(|ui, r, _, open, _| {
                let c = r.center();
                let y = if open { -2. } else { 2. };
                ui.painter().line_segment(
                    [c + vec2(-5., -y), c + vec2(0., y)],
                    Stroke::new(1.6_f32, INK_SOFT),
                );
                ui.painter().line_segment(
                    [c + vec2(0., y), c + vec2(5., -y)],
                    Stroke::new(1.6_f32, INK_SOFT),
                );
            })
            .selected_text(RichText::new(selected).size(14.))
            .truncate()
            .show_ui(ui, |ui| {
                ui.spacing_mut().button_padding = vec2(12., 8.);
                ui.style_mut().wrap_mode = Some(egui::TextWrapMode::Truncate);
                options(ui)
            })
            .response
            .on_hover_text(selected);
    });
}

#[derive(Default)]
struct NewDriveFolder {
    name: String,
    creation: Option<Load<DriveFolder>>,
}

#[derive(Default)]
pub(super) struct DrivePicker {
    drives: Load<Vec<Drive>>,
    index: usize,
    path: Vec<DriveFolder>,
    children: Load<Vec<DriveFolder>>,
    locations: Load<Vec<DriveFolder>>,
    location: Option<DriveFolder>,
    browsing: bool,
    new_folder: Option<NewDriveFolder>,
}

impl DrivePicker {
    fn destination_label(&self) -> Option<String> {
        let Load::Ready(drives) = &self.drives else {
            return None;
        };
        let drive = drives.get(self.index)?;
        let path = std::iter::once(self.location.as_ref().map_or("My Drive", |root| &root.name))
            .chain(self.path.iter().map(|f| f.name.as_str()))
            .collect::<Vec<_>>()
            .join(" / ");
        Some(format!("{} · {path}", drive.label()))
    }

    fn destination(&self) -> Option<(&str, &str)> {
        let Load::Ready(drives) = &self.drives else {
            return None;
        };
        let drive = drives.get(self.index)?;
        Some((
            &drive.id,
            self.path
                .last()
                .or(self.location.as_ref())
                .map_or("root", |folder| &folder.id),
        ))
    }

    fn show_new_folder(&mut self, ui: &mut Ui, app: &FlixisxApp, connection: String) {
        let location = self.location.as_ref().map_or("root", |folder| &folder.id);
        let parent = self.path.last().map_or(location, |folder| &folder.id);
        let Some(folder) = &mut self.new_folder else {
            return;
        };
        let busy = matches!(folder.creation, Some(Load::Idle | Load::Waiting(_)));
        let mut cancel = false;
        ui.horizontal(|ui| {
            if ui
                .add_enabled(
                    !busy,
                    egui::TextEdit::singleline(&mut folder.name).hint_text("Folder name"),
                )
                .changed()
            {
                folder.creation = None;
            }
            if folder.creation.is_none()
                && ui
                    .add_enabled(!folder.name.trim().is_empty(), Button::new("Create"))
                    .clicked()
            {
                folder.creation = Some(Load::Idle);
            }
            cancel = ui.add_enabled(!busy, Button::new("Cancel")).clicked();
        });
        if cancel {
            self.new_folder = None;
            return;
        }
        if let Some(creation) = &mut folder.creation {
            let api = app.api.clone();
            let name = folder.name.trim().to_owned();
            let parent = parent.to_owned();
            let location = location.to_owned();
            if let Some(created) = creation.show(ui, app, async move {
                api.create_drive_folder(&connection, &parent, &location, &name)
                    .await
            }) {
                self.path.push(created.clone());
                self.children = Load::Idle;
                self.new_folder = None;
                ui.ctx().request_repaint();
            }
        }
    }

    fn show(
        &mut self,
        ui: &mut Ui,
        app: &FlixisxApp,
        category: &mut Option<String>,
        total: u64,
    ) -> bool {
        ui.label(
            RichText::new("Google Drive")
                .font(semibold(13.))
                .color(INK_SOFT),
        );
        let api = app.api.clone();
        let Some(drives) = self.drives.show(ui, app, async move {
            let drives: Vec<_> = api
                .drives()
                .await?
                .into_iter()
                .filter(|d| d.can_upload && !d.needs_reconnect)
                .collect();
            if drives.is_empty() {
                anyhow::bail!("Connect a Drive and allow uploads in Settings.");
            }
            Ok(drives)
        }) else {
            return false;
        };
        let old = self.index;
        ui.add_enabled_ui(self.new_folder.is_none(), |ui| {
            selector(ui, "upload-drive", drives[self.index].label(), |ui| {
                for (index, drive) in drives.iter().enumerate() {
                    ui.selectable_value(&mut self.index, index, drive.label());
                }
            });
        });
        if old != self.index {
            self.path.clear();
            self.children = Load::Idle;
            self.locations = Load::Idle;
            self.location = None;
        }
        let drive = &drives[self.index];
        let shared_drive = self.location.as_ref().is_some_and(|root| root.id != "root");
        let personal_quota = drive.quota.as_ref().filter(|_| !shared_drive);
        let free = personal_quota.and_then(|quota| Some(quota.limit?.saturating_sub(quota.usage?)));
        let enough_space = free.is_none_or(|free| total <= free);
        if let Some(quota) = personal_quota {
            if let (Some(used), Some(limit)) = (quota.usage, quota.limit.filter(|&n| n > 0)) {
                ui.add(
                    egui::ProgressBar::new((used as f32 / limit as f32).clamp(0., 1.))
                        .desired_height(5.)
                        .fill(ACCENT),
                );
            }
        }
        ui.label(
            RichText::new(free.map_or_else(
                || {
                    if shared_drive {
                        "Google Drive checks shared storage during upload".into()
                    } else {
                        "No storage limit reported".into()
                    }
                },
                |space| {
                    if enough_space {
                        format!("{} available", format_size(space))
                    } else {
                        format!(
                            "{} selected · {} available",
                            format_size(total),
                            format_size(space)
                        )
                    }
                },
            ))
            .size(12.)
            .color(if enough_space { INK_SOFT } else { DANGER }),
        );

        ui.add_space(4.);
        ui.label(
            RichText::new("Physical Drive folder")
                .font(semibold(13.))
                .color(INK_SOFT),
        );
        let path = std::iter::once(self.location.as_ref().map_or("My Drive", |root| &root.name))
            .chain(self.path.iter().map(|folder| folder.name.as_str()))
            .collect::<Vec<_>>()
            .join(" / ");
        ui.horizontal(|ui| {
            if ui
                .add_enabled(
                    self.new_folder.is_none(),
                    Button::new(if self.browsing {
                        "Use this folder"
                    } else {
                        "Browse folders"
                    }),
                )
                .clicked()
            {
                self.browsing = !self.browsing;
            }
            ui.add(egui::Label::new(&path).truncate())
                .on_hover_text(&path);
        });
        if self.new_folder.is_some() {
            let connection = drive.id.clone();
            self.show_new_folder(ui, app, connection);
        } else if self.browsing {
            let connection = drive.id.clone();
            let api = app.api.clone();
            if let Some(locations) =
                self.locations.show(
                    ui,
                    app,
                    async move { api.drive_locations(&connection).await },
                )
            {
                if locations.len() > 1 {
                    let mut chosen = None;
                    selector(
                        ui,
                        "upload-drive-location",
                        self.location.as_ref().map_or("My Drive", |root| &root.name),
                        |ui| {
                            for location in locations {
                                let selected =
                                    self.location.as_ref().map_or("root", |f| &f.id) == location.id;
                                if ui.selectable_label(selected, &location.name).clicked() {
                                    chosen = Some(location.clone());
                                }
                            }
                        },
                    );
                    if let Some(location) = chosen {
                        self.location = Some(location);
                        self.path.clear();
                        self.children = Load::Idle;
                    }
                }
            }
            if ui
                .add_enabled(!self.path.is_empty(), Button::new("Up one level"))
                .clicked()
            {
                self.path.pop();
                self.children = Load::Idle;
            }
            let connection = drive.id.clone();
            let location = self.location.as_ref().map(|f| f.id.clone());
            let parent = self
                .path
                .last()
                .or(self.location.as_ref())
                .map_or("root", |f| &f.id)
                .to_owned();
            let api = app.api.clone();
            let mut next = None;
            if let Some(children) = self.children.show(ui, app, async move {
                api.drive_folders(&connection, &parent, location.as_deref())
                    .await
            }) {
                if children.is_empty() {
                    ui.label(RichText::new("No subfolders").color(INK_MUTED));
                }
                vertical_scroll()
                    .id_salt("upload-drive-folders")
                    .max_height(118.)
                    .show(ui, |ui| {
                        for folder in children {
                            if ui.selectable_label(false, &folder.name).clicked() {
                                next = Some(folder.clone());
                            }
                        }
                    });
            }
            if let Some(folder) = next {
                self.path.push(folder);
                self.children = Load::Idle;
            }
            if ui.button("New folder").clicked() {
                self.new_folder = Some(NewDriveFolder::default());
            }
        }

        ui.add_space(4.);
        ui.label(
            RichText::new("Flixisx category")
                .font(semibold(13.))
                .color(INK_SOFT),
        );
        let choices = app.video_category_choices();
        if !choices.iter().any(|(id, _)| Some(id) == category.as_ref()) {
            *category = None;
        }
        let selected = choices
            .iter()
            .find(|(id, _)| Some(id) == category.as_ref())
            .map_or("Uncategorized", |(_, path)| path);
        selector(ui, "upload-category", selected, |ui| {
            ui.selectable_value(category, None, "Uncategorized");
            for (id, path) in &choices {
                ui.selectable_value(category, Some(id.clone()), path);
            }
        });
        enough_space && !self.browsing
    }
}

impl FlixisxApp {
    pub(super) fn upload_header(&mut self, ui: &mut Ui) {
        let movies = self.mode == AppMode::Movies;
        let banner = row(ui, 104.);
        let compact = banner.width() < 580.;
        let p = ui.painter();
        p.rect_filled(banner, 15, BG_SURFACE);
        p.rect_stroke(banner, 15, Stroke::new(1_f32, BORDER), StrokeKind::Inside);
        let center = banner.left_center() + vec2(48., 0.);
        let x = if compact { 16. } else { 92. };
        if !compact {
            p.circle_filled(center, 28., ACCENT.gamma_multiply(0.12));
            self.assets.icon(p, Icon::Upload, center, 26., ACCENT);
        }
        let start = banner.left_center() + vec2(x, 0.);
        let width = banner.width() - x - 172.;
        clipped(
            p,
            start - vec2(0., 13.),
            width,
            if movies {
                "Upload videos"
            } else {
                "Upload songs"
            },
            display_font(20.),
            INK_PRIMARY,
        );
        clipped(
            p,
            start + vec2(0., 14.),
            width,
            match (movies, compact) {
                (true, true) => "Drop video files here",
                (false, true) => "Drop audio files here",
                (true, false) => "Drop files here to upload them to Google Drive",
                (false, false) => "Drop audio files here to upload them to your music library",
            },
            FontId::proportional(13.),
            INK_MUTED,
        );
        let choose = Rect::from_center_size(banner.right_center() - vec2(90., 0.), vec2(140., 38.));
        let (icon, label) = if self.upload.is_some() {
            (Icon::Upload, "View upload")
        } else {
            (Icon::Plus, "Choose files")
        };
        if self.action(ui, choose, icon, label, true) {
            self.pick_media_files();
        }

        ui.add_space(16.);
        self.folder_filters(ui);
    }

    pub(super) fn selected_upload_folder(&self) -> Option<&Folder> {
        let id = self.selected_folder.as_deref()?;
        self.folders.iter().find(|f| {
            f.id == id && (f.kind.as_deref() == Some("video")) == (self.mode == AppMode::Movies)
        })
    }

    pub(super) fn upload_manager(&mut self, ui: &mut Ui) {
        let movies = self.mode == AppMode::Movies;
        let list = self.filtered_tracks();
        let toolbar = row(ui, 46.);
        let create =
            Rect::from_center_size(toolbar.right_center() - vec2(72., 0.), vec2(144., 33.));
        let total: u64 = list.iter().map(|v| v.size).sum();
        let selected = self.selected_upload_folder().cloned();
        if let Some(folder) = &selected {
            let label = if movies {
                "Delete category"
            } else {
                "Delete folder"
            };
            let delete =
                Rect::from_center_size(create.left_center() - vec2(90., 0.), vec2(154., 33.));
            let response =
                hit(ui, delete, label).on_hover_text(format!("{label} · {}", folder.name));
            let p = ui.painter();
            if response.hovered() {
                p.rect_filled(delete, 16, DANGER.gamma_multiply(0.10));
            }
            self.assets.icon(
                p,
                Icon::Trash,
                delete.left_center() + vec2(20., 0.),
                17.,
                DANGER,
            );
            text(
                p,
                delete.left_center() + vec2(35., 0.),
                label,
                semibold(13.),
                DANGER,
            );
            if response.clicked() {
                self.editor = Some(Editor::new(Change::DeleteFolder(folder.clone())));
            }
        }
        clipped(
            ui.painter(),
            toolbar.left_center(),
            toolbar.width() - if selected.is_some() { 330. } else { 158. },
            &format!(
                "{}   ·   {}",
                count(list.len() as u64, if movies { "video" } else { "song" }),
                format_size(total)
            ),
            semibold(14.),
            INK_SOFT,
        );
        let category_parent = self.selected_upload_folder().map(|f| f.id.clone());
        let new_label = if movies && category_parent.is_some() {
            "New subcategory"
        } else if movies {
            "New category"
        } else {
            "New folder"
        };
        if self.action(ui, create, Icon::NewFolder, new_label, false) {
            self.editor = Some(Editor::new(if movies {
                Change::NewCategory(category_parent)
            } else {
                Change::NewFolder(self.selected_folder.clone())
            }));
        }
        if list.is_empty() {
            let msg = if !self.search.trim().is_empty() {
                if movies {
                    "No matching videos."
                } else {
                    "No matching songs."
                }
            } else if movies {
                "Choose files or drop a video here to get started."
            } else if !self
                .folders
                .iter()
                .any(|f| f.kind.as_deref() != Some("video"))
            {
                "Create a music folder to start uploading songs."
            } else {
                "Choose files or drop audio here to get started."
            };
            self.empty(ui, if movies { Icon::Movie } else { Icon::Music }, msg);
            return;
        }
        vertical_scroll()
            .id_salt(("manage", self.mode, &self.selected_folder, &self.search))
            .auto_shrink([false, false])
            .show_rows(ui, 66., list.len(), |ui, rows| {
                for i in rows {
                    let track = &list[i];
                    let r = row(ui, 66.).shrink2(vec2(0., 2.));
                    ui.push_id(&track.id, |ui| {
                        let preview = hit(
                            ui,
                            Rect::from_min_max(
                                r.min,
                                r.max - vec2(if movies { 220. } else { 154. }, 0.),
                            ),
                            &track.title,
                        )
                        .on_hover_text(&track.title);
                        let p = ui.painter();
                        if ui.rect_contains_pointer(r) {
                            p.rect_filled(r, 10, BG_ELEVATED);
                        }
                        let size = if movies {
                            vec2(76., 44.)
                        } else {
                            Vec2::splat(44.)
                        };
                        let cover = Rect::from_center_size(
                            r.left_center() + vec2(8. + size.x * 0.5, 0.),
                            size,
                        );
                        self.cover(p, cover, track, 6);
                        let at = cover.right_center() + vec2(14., 0.);
                        let folder = self
                            .folders
                            .iter()
                            .find(|f| f.id == track.folder_id)
                            .map_or(if movies { "Uncategorised" } else { "No folder" }, |f| {
                                f.name.as_str()
                            });
                        let info = if movies {
                            folder.to_owned()
                        } else {
                            format!("{}   ·   {folder}", artist(track))
                        };
                        let available = r.right() - at.x - if movies { 230. } else { 166. };
                        clipped(
                            p,
                            at - vec2(0., 10.),
                            available,
                            title(track),
                            semibold(14.),
                            INK_PRIMARY,
                        );
                        clipped(
                            p,
                            at + vec2(0., 11.),
                            available,
                            &format!(
                                "{info}   ·   {}   ·   {}",
                                format_duration(track.duration),
                                format_size(track.size)
                            ),
                            FontId::proportional(12.),
                            INK_MUTED,
                        );
                        if preview.clicked() {
                            self.play_list(list.clone(), i);
                        }
                        if movies {
                            let more = self.icon_button(
                                ui,
                                r.right_center() - vec2(185., 0.),
                                Icon::More,
                                "Video options",
                                INK_SOFT,
                            );
                            let popup = more.id.with("manage-video-options");
                            if more.clicked() {
                                ui.memory_mut(|memory| memory.toggle_popup(popup));
                            }
                            egui::popup::popup_below_widget(
                                ui,
                                popup,
                                &more,
                                egui::PopupCloseBehavior::CloseOnClick,
                                |ui| {
                                    if ui.button("Set category").clicked() {
                                        self.editor = Some(Editor::new(Change::CategorizeVideo(
                                            track.clone(),
                                        )));
                                    }
                                    if ui.button("Omit video").clicked() {
                                        self.editor =
                                            Some(Editor::new(Change::OmitVideo(track.clone())));
                                    }
                                    if self.sharing.available && ui.button("Share video").clicked()
                                    {
                                        self.open_share("video", &track.id, title(track));
                                    }
                                },
                            );
                        }
                        let rename = Rect::from_center_size(
                            r.right_center() - vec2(116., 0.),
                            vec2(70., 32.),
                        );
                        let res = hit(
                            ui,
                            rename,
                            if movies {
                                "Rename video"
                            } else {
                                "Rename song"
                            },
                        );
                        ui.painter().text(
                            rename.center(),
                            Align2::CENTER_CENTER,
                            "Rename",
                            semibold(12.5),
                            if res.hovered() { ACCENT } else { INK_SOFT },
                        );
                        if res.clicked() {
                            self.editor = Some(Editor::new(Change::RenameTrack(track.clone())));
                        }
                        if self
                            .icon_button(
                                ui,
                                r.right_center() - vec2(60., 0.),
                                Icon::Folder,
                                if movies {
                                    "Move to category"
                                } else {
                                    "Move to folder"
                                },
                                INK_SOFT,
                            )
                            .clicked()
                        {
                            self.editor = Some(Editor::new(if movies {
                                Change::CategorizeVideo(track.clone())
                            } else {
                                Change::MoveTrack(track.clone())
                            }));
                        }
                        if self
                            .icon_button(
                                ui,
                                r.right_center() - vec2(21., 0.),
                                Icon::Trash,
                                if movies {
                                    "Delete video"
                                } else {
                                    "Delete song"
                                },
                                INK_MUTED,
                            )
                            .clicked()
                        {
                            self.editor = Some(Editor::new(Change::DeleteTrack(track.clone())));
                        }
                    });
                }
            });
    }
}
