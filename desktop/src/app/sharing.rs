use super::*;
use crate::models::{AccessList, Directory, Grant, ShareTarget, ShareUser, SharedLibrary};
use reqwest::Method;
use serde_json::json;
use std::collections::{BTreeMap, HashSet};
use tokio::sync::oneshot;

type Task<T> = Option<oneshot::Receiver<anyhow::Result<T>>>;

// A receiver belongs to its dialog and account. Dropping it on a search change,
// navigation or sign-out prevents late responses from replacing the new results.
fn run<T: Send + 'static>(
    rt: &Handle,
    work: impl std::future::Future<Output = anyhow::Result<T>> + Send + 'static,
) -> Task<T> {
    let (send, rx) = oneshot::channel();
    rt.spawn(async move {
        let _ = send.send(work.await);
    });
    Some(rx)
}
fn done<T>(task: &mut Task<T>) -> Option<anyhow::Result<T>> {
    let result = match task.as_mut()?.try_recv() {
        Ok(v) => v,
        Err(oneshot::error::TryRecvError::Empty) => return None,
        Err(_) => Err(anyhow::anyhow!("Request interrupted")),
    };
    *task = None;
    Some(result)
}

#[derive(Default)]
pub(super) struct Sharing {
    pub(super) available: bool,
    pub(super) folder: Option<String>,
    pub(super) library: SharedLibrary,
    loading: Task<Option<SharedLibrary>>,
    next_check: Option<Instant>,
    error: Option<String>,
    pub(super) load_error: Option<String>,
    picker: Option<Picker>,
    edit: Option<Edit>,
    saving: Task<()>,
}

struct Picker {
    target: ShareTarget,
    query: String,
    people: Vec<ShareUser>,
    roles: BTreeMap<String, String>,
    grants: Vec<Grant>,
    cursor: Option<String>,
    search_at: Option<Instant>,
    directory: Task<Directory>,
    access: Task<AccessList>,
    loaded: bool,
    removing: Option<Grant>,
    error: Option<String>,
    search_error: Option<String>,
    clear_selection: bool,
}

fn role_label(role: &str) -> &'static str {
    if role == "editor" {
        "Editor"
    } else {
        "Viewer"
    }
}

fn role_picker(ui: &mut Ui, id: &str, role: &mut String) -> bool {
    let before = role.clone();
    egui::ComboBox::from_id_salt(id)
        .width(84.)
        .selected_text(role_label(role))
        .show_ui(ui, |ui| {
            ui.selectable_value(role, "viewer".into(), "Viewer");
            ui.selectable_value(role, "editor".into(), "Editor");
        });
    *role != before
}

fn person(ui: &mut Ui, user: &ShareUser) {
    let (rect, _) = ui.allocate_exact_size(vec2(32., 32.), Sense::hover());
    ui.painter()
        .circle_filled(rect.center(), 16., ACCENT.gamma_multiply(0.18));
    let initials: String = user
        .name
        .split_whitespace()
        .take(2)
        .filter_map(|s| s.chars().next())
        .collect();
    ui.painter().text(
        rect.center(),
        Align2::CENTER_CENTER,
        initials.to_uppercase(),
        semibold(13.),
        ACCENT_SOFT,
    );
    let (r, res) = ui.allocate_exact_size(
        vec2((ui.available_width() - 160.).max(85.), 40.),
        Sense::hover(),
    );
    clipped(
        ui.painter(),
        r.left_center() - vec2(0., 9.),
        r.width(),
        &user.name,
        semibold(14.),
        INK_PRIMARY,
    );
    clipped(
        ui.painter(),
        r.left_center() + vec2(0., 10.),
        r.width(),
        &format!("@{}", user.handle),
        FontId::proportional(11.),
        INK_MUTED,
    );
    res.on_hover_text(format!("{}\n@{}", user.name, user.handle));
}

impl Picker {
    fn new(target: ShareTarget, rt: &Handle, api: FlixisxApi) -> Self {
        let t = target.clone();
        Self {
            target,
            query: String::new(),
            people: vec![],
            roles: BTreeMap::new(),
            grants: vec![],
            cursor: None,
            search_at: Some(Instant::now()),
            directory: None,
            access: run(rt, async move { api.access(&t).await }),
            loaded: false,
            removing: None,
            error: None,
            search_error: None,
            clear_selection: false,
        }
    }

    fn poll(&mut self, app: &mut FlixisxApp) {
        if self.search_at.is_some_and(|t| Instant::now() >= t) {
            self.search_at = None;
            let api = app.api.clone();
            let query = self.query.clone();
            let cursor = self.cursor.clone().unwrap_or_default();
            self.directory = run(&app.rt, async move { api.directory(&query, &cursor).await });
        }
        if let Some(result) = done(&mut self.directory) {
            match result {
                Ok(page) => {
                    self.people.extend(page.users);
                    self.cursor = page.next_cursor;
                }
                Err(e) => self.search_error = Some(e.to_string()),
            }
        }
        if let Some(result) = done(&mut self.access) {
            match result {
                Ok(data) => {
                    self.loaded = true;
                    self.error = None;
                    self.grants = data.grants;
                    if self.clear_selection {
                        self.roles.clear();
                        app.notice = Some(("Sharing updated".into(), Instant::now()));
                    }
                }
                Err(e) => self.error = Some(e.to_string()),
            }
            self.clear_selection = false;
        }
    }
    fn save(&mut self, app: &FlixisxApp, roles: BTreeMap<String, String>) {
        let api = app.api.clone();
        let target = self.target.clone();
        self.access = run(&app.rt, async move { api.share(&target, roles).await });
    }

    fn show(&mut self, app: &mut FlixisxApp, ui: &mut Ui) -> bool {
        let mut close = false;
        ui.heading(format!("Share {}", self.target.name));
        if ui
            .add(
                TextEdit::singleline(&mut self.query)
                    .char_limit(100)
                    .desired_width(f32::INFINITY)
                    .hint_text("Search by name or handle"),
            )
            .changed()
        {
            self.directory = None;
            self.people.clear();
            self.search_error = None;
            self.cursor = None;
            self.search_at = Some(Instant::now() + Duration::from_millis(250));
        }
        let mut grant_update = None;
        let mut source = None;
        let ready = self.access.is_none() && self.loaded && self.removing.is_none();
        ui.add_enabled_ui(ready, |ui| {
            vertical_scroll()
                .id_salt(("share-users", &self.query))
                .max_height((ui.ctx().screen_rect().height() * 0.45).min(400.))
                .show(ui, |ui| {
                    ui.set_min_width(ui.available_width());
                    if self.query.is_empty() && !self.grants.is_empty() {
                        ui.strong("People with access");
                        for grant in &self.grants {
                            ui.horizontal(|ui| {
                                person(ui, &grant.user);
                                if grant.source_id != self.target.id {
                                    if ui
                                        .link(format!(
                                            "{} via {}",
                                            role_label(&grant.role),
                                            grant.source_name
                                        ))
                                        .clicked()
                                    {
                                        source = Some(ShareTarget {
                                            kind: "folder",
                                            id: grant.source_id.clone(),
                                            name: grant.source_name.clone(),
                                        });
                                    }
                                } else {
                                    let mut role = grant.role.clone();
                                    if role_picker(ui, &grant.user.id, &mut role) {
                                        grant_update =
                                            Some(BTreeMap::from([(grant.user.id.clone(), role)]));
                                    }
                                    if ui.small_button("Remove").clicked() {
                                        self.removing = Some(grant.clone());
                                    }
                                }
                            });
                        }
                        ui.separator();
                    }
                    ui.strong("People");
                    for user in &self.people {
                        ui.horizontal(|ui| {
                            person(ui, user);
                            if self
                                .grants
                                .iter()
                                .any(|g| g.source_id == self.target.id && g.user.id == user.id)
                            {
                                ui.label("Has access");
                                return;
                            }
                            let mut selected = self.roles.contains_key(&user.id);
                            if ui.checkbox(&mut selected, "").changed() {
                                if selected {
                                    self.roles.insert(user.id.clone(), "viewer".into());
                                } else {
                                    self.roles.remove(&user.id);
                                }
                            }
                            if let Some(role) = self.roles.get_mut(&user.id) {
                                role_picker(ui, &user.id, role);
                            }
                        });
                    }
                    if self.directory.is_some() || self.search_at.is_some() {
                        ui.spinner();
                    } else if self.search_error.is_none() {
                        if self.people.is_empty() {
                            ui.label("No users found");
                        }
                        if self.cursor.is_some()
                            && ui.is_rect_visible(Rect::from_min_size(
                                ui.next_widget_position(),
                                vec2(20., 12.),
                            ))
                        {
                            self.search_at = Some(Instant::now());
                        }
                    }
                });
        });
        if let Some(target) = source {
            *self = Self::new(target, &app.rt, app.api.clone());
            return false;
        }
        if let Some(roles) = grant_update {
            self.save(app, roles);
        }
        if let Some(g) = self.removing.clone() {
            let remains = self
                .grants
                .iter()
                .filter(|x| x.user.id == g.user.id && x.source_id != self.target.id)
                .max_by_key(|x| x.role == "editor")
                .map(|x| role_label(&x.role))
                .unwrap_or("None");
            ui.label(format!(
                "Remove {}? Remaining access here: {remains}",
                g.user.name
            ));
            ui.horizontal(|ui| {
                if ui.button("Remove access").clicked() {
                    let api = app.api.clone();
                    let target = self.target.clone();
                    self.access = run(
                        &app.rt,
                        async move { api.revoke(&target, &g.user.id).await },
                    );
                    self.removing = None;
                }
                if ui.button("Keep access").clicked() {
                    self.removing = None;
                }
            });
        }
        if let Some(msg) = &self.search_error {
            ui.colored_label(DANGER, msg);
            if ui.button("Retry search").clicked() {
                self.search_error = None;
                self.search_at = Some(Instant::now());
            }
        }
        if let Some(msg) = &self.error {
            ui.colored_label(DANGER, msg);
            if !self.loaded && ui.button("Retry").clicked() {
                *self = Self::new(self.target.clone(), &app.rt, app.api.clone());
            }
        }
        ui.horizontal(|ui| {
            if ui.button("Done").clicked() {
                close = true;
            }
            if self.access.is_some() {
                ui.spinner();
            }
            ui.with_layout(Layout::right_to_left(Align::Center), |ui| {
                if ui
                    .add_enabled(
                        ready && !self.roles.is_empty(),
                        Button::new(format!("Share · {} selected", self.roles.len())).fill(ACCENT),
                    )
                    .clicked()
                {
                    self.clear_selection = true;
                    self.save(app, self.roles.clone());
                }
            });
        });
        close
    }
}

#[derive(Default)]
struct Edit {
    track: Option<Track>,
    title: String,
    artist: String,
    album: String,
}

impl FlixisxApp {
    pub(super) fn share_button(
        &mut self,
        ui: &mut Ui,
        center: Pos2,
        kind: &'static str,
        id: &str,
        name: &str,
    ) {
        if !self.sharing.available {
            return;
        }
        let rect = Rect::from_center_size(center, vec2(54., 30.));
        let res = hit(ui, rect, "Share");
        ui.painter().text(
            center,
            Align2::CENTER_CENTER,
            "Share",
            semibold(13.),
            if res.hovered() { ACCENT } else { INK_SOFT },
        );
        if res.clicked() {
            self.open_share(kind, id, name);
        }
    }

    pub(super) fn sharing_open(&self) -> bool {
        self.sharing.picker.is_some() || self.sharing.edit.is_some()
    }

    pub(super) fn open_share(&mut self, kind: &'static str, id: &str, name: &str) {
        if self.sharing.available {
            self.sharing.picker = Some(Picker::new(
                ShareTarget {
                    kind,
                    id: id.into(),
                    name: name.into(),
                },
                &self.rt,
                self.api.clone(),
            ));
        }
    }

    pub(super) fn refresh_shares(&mut self) {
        let api = self.api.clone();
        self.sharing.loading = run(&self.rt, async move { api.shared_library().await });
    }

    pub(super) fn poll_sharing(&mut self, ctx: &egui::Context) {
        if self.config.token.is_none() {
            return;
        }
        if let Some(result) = done(&mut self.sharing.saving) {
            match result {
                Ok(()) => {
                    self.sharing.edit = None;
                    self.notice = Some(("Shared library updated".into(), Instant::now()));
                    self.sharing.error = None;
                }
                Err(e) => {
                    self.sharing.error = Some(e.to_string());
                }
            }
            self.refresh_shares();
        }
        if let Some(result) = done(&mut self.sharing.loading) {
            self.sharing.next_check = Some(Instant::now() + Duration::from_secs(20));
            let library = match result {
                Ok(optional) => {
                    self.sharing.load_error = None;
                    self.sharing.available = optional.is_some();
                    optional.unwrap_or_default()
                }
                Err(e) => {
                    self.sharing.load_error = Some(e.to_string());
                    SharedLibrary::default()
                }
            };
            let ids = library
                .tracks
                .iter()
                .map(|s| s.track.id.as_str())
                .collect::<HashSet<_>>();
            let allowed = |item: &Item| !item.shared() || ids.contains(item.id.as_str());
            self.queue.retain_access(allowed);
            if self.current_track.as_ref().is_some_and(|t| !allowed(t))
                || self
                    .resolving_target
                    .as_ref()
                    .is_some_and(|(t, _, _)| !allowed(t))
            {
                self.close_movie(ctx);
                self.movie = Default::default();
                self.now_playing = false;
                self.status_toast = Some("Shared media unavailable".into());
            }
            if self
                .sharing
                .library
                .tracks
                .iter()
                .any(|t| !ids.contains(t.track.id.as_str()))
            {
                self.covers = CoverCache::new();
            }
            if self
                .sharing
                .folder
                .as_ref()
                .is_some_and(|id| !library.folders.iter().any(|f| &f.id == id))
            {
                self.sharing.folder = None;
            }
            if let Some(edit) = &self.sharing.edit {
                let valid = match &edit.track {
                    Some(t) => library
                        .tracks
                        .iter()
                        .any(|s| s.track.id == t.id && s.role == "editor"),
                    None => library
                        .folders
                        .iter()
                        .any(|f| Some(&f.id) == self.sharing.folder.as_ref() && f.role == "editor"),
                };
                if !valid {
                    self.sharing.edit = None;
                }
            }
            self.sharing.library = library;
        }
        if self.sharing.loading.is_none()
            && self.sharing.next_check.is_some_and(|t| Instant::now() >= t)
            && (self.tab == NavTab::Shared
                || self.current_track.as_ref().is_some_and(|t| t.shared())
                || self.queue.entries().iter().any(|entry| entry.item.shared()))
        {
            self.refresh_shares();
        }
    }

    pub(super) fn shared_view(&mut self, ui: &mut Ui) {
        let movies = self.mode == AppMode::Movies;
        let data = &self.sharing.library;
        let current = data
            .folders
            .iter()
            .find(|f| Some(&f.id) == self.sharing.folder.as_ref())
            .cloned();
        let q = self.search.trim().to_lowercase();
        let folders = data
            .folders
            .iter()
            .filter(|f| {
                !movies
                    && (if q.is_empty() {
                        f.parent_id == self.sharing.folder
                    } else {
                        f.name.to_lowercase().contains(&q)
                            || f.owner.name.to_lowercase().contains(&q)
                    })
            })
            .cloned()
            .collect::<Vec<_>>();
        let songs = data
            .tracks
            .iter()
            .filter(|s| {
                s.track.is_video() == movies
                    && (if q.is_empty() {
                        movies || Some(&s.track.folder_id) == self.sharing.folder.as_ref()
                    } else {
                        s.track.title.to_lowercase().contains(&q)
                            || s.track.artist.to_lowercase().contains(&q)
                            || s.owner.name.to_lowercase().contains(&q)
                    })
            })
            .cloned()
            .collect::<Vec<_>>();
        let busy = self.sharing.saving.is_some();
        ui.horizontal(|ui| {
            if let Some(f) = &current {
                if ui.button("Back").clicked() {
                    self.sharing.folder = f.parent_id.clone();
                    self.refresh_shares();
                }
                ui.add(egui::Label::new(RichText::new(&f.name).strong()).truncate())
                    .on_hover_text(&f.name);
                if f.role == "editor" && !busy {
                    if ui.button("New folder").clicked() {
                        self.sharing.edit = Some(Edit::default());
                    }
                    if ui.button("Upload songs").clicked() {
                        let folder = f.id.clone();
                        let api = self.api.clone();
                        self.sharing.saving = run(&self.rt, async move {
                            if let Some(files) = rfd::AsyncFileDialog::new()
                                .add_filter("Music", crate::api::AUDIO_EXTENSIONS)
                                .pick_files()
                                .await
                            {
                                for file in files {
                                    api.upload_song(&folder, file.path(), |_, _| {}).await?;
                                }
                            }
                            Ok(())
                        });
                    }
                }
            } else {
                ui.label(if movies { "Videos" } else { "Music folders" });
            }
            if busy || self.sharing.loading.is_some() {
                ui.spinner();
            }
            if ui.button("Refresh").clicked() {
                self.sharing.error = None;
                self.refresh_shares();
            }
        });
        if let Some(error) = self
            .sharing
            .load_error
            .clone()
            .or_else(|| self.sharing.error.clone())
        {
            ui.colored_label(DANGER, error);
            if ui.button("Retry").clicked() {
                self.sharing.error = None;
                self.refresh_shares();
            }
        } else if songs.is_empty() && folders.is_empty() && self.sharing.loading.is_none() {
            ui.label(if !q.is_empty() {
                "No matches"
            } else if current.is_some() {
                "This folder is empty"
            } else {
                "Nothing shared with you yet"
            });
        }
        ui.add_space(10.);
        vertical_scroll()
            .id_salt(("shared", self.sharing.folder.clone(), movies))
            .show(ui, |ui| {
                for f in folders {
                    let r = row(ui, 60.);
                    if !ui.is_rect_visible(r) {
                        continue;
                    }
                    let res = hit(ui, r, &f.name);
                    if res.hovered() {
                        ui.painter().rect_filled(r, 8, BG_SURFACE);
                    }
                    self.assets.icon(
                        ui.painter(),
                        Icon::Folder,
                        r.left_center() + vec2(26., 0.),
                        24.,
                        ACCENT_SOFT,
                    );
                    shared_labels(ui, r, &f.name, &f.owner, &f.role);
                    if res.clicked() {
                        self.search.clear();
                        self.sharing.folder = Some(f.id);
                        self.refresh_shares();
                    }
                }
                for (i, s) in songs.iter().enumerate() {
                    let r = row(ui, 64.);
                    if !ui.is_rect_visible(r) {
                        continue;
                    }
                    let res = hit(
                        ui,
                        Rect::from_min_max(r.min, r.max - vec2(70., 0.)),
                        &s.track.title,
                    );
                    if res.hovered() {
                        ui.painter().rect_filled(r, 8, BG_SURFACE);
                    }
                    self.cover(
                        ui.painter(),
                        Rect::from_center_size(r.left_center() + vec2(26., 0.), vec2(44., 44.)),
                        &s.track,
                        7,
                    );
                    shared_labels(ui, r, title(&s.track), &s.owner, &s.role);
                    if res.clicked() {
                        if movies {
                            self.play_list(vec![Arc::new(s.track.clone())], 0);
                        } else {
                            self.play_list(
                                songs.iter().map(|s| Arc::new(s.track.clone())).collect(),
                                i,
                            );
                        }
                        self.refresh_shares();
                    }
                    if s.role == "editor"
                        && !busy
                        && ui
                            .put(
                                Rect::from_center_size(
                                    r.right_center() - vec2(34., 0.),
                                    vec2(60., 30.),
                                ),
                                Button::new("Edit"),
                            )
                            .clicked()
                    {
                        self.sharing.error = None;
                        self.sharing.edit = Some(Edit {
                            track: Some(s.track.clone()),
                            title: s.track.title.clone(),
                            artist: s.track.artist.clone(),
                            album: s.track.album.clone(),
                        });
                    }
                }
            });
    }

    pub(super) fn sharing_dialogs(&mut self, ctx: &egui::Context) {
        if !self.sharing_open() {
            return;
        }
        let mut close = false;
        let frame = Frame::new()
            .fill(BG_SURFACE)
            .corner_radius(16)
            .inner_margin(Margin::same(22))
            .stroke(Stroke::new(1.0_f32, BORDER));
        let modal = egui::Modal::new(egui::Id::new("sharing-dialog"))
            .frame(frame)
            .show(ctx, |ui| {
                ui.set_width((ctx.screen_rect().width() - 70.).clamp(300., 480.));
                ui.spacing_mut().item_spacing.y = 10.;
                if let Some(mut picker) = self.sharing.picker.take() {
                    picker.poll(self);
                    close = picker.show(self, ui);
                    self.sharing.picker = Some(picker);
                } else if let Some(edit) = &mut self.sharing.edit {
                    let folder = self.sharing.folder.as_ref();
                    let folders = &self.sharing.library.folders;
                    let busy = self.sharing.saving.is_some();
                    let mut write = None;
                    ui.heading(if edit.track.is_some() {
                        "Edit details"
                    } else {
                        "New folder"
                    });
                    ui.label(if edit.track.is_some() {
                        "Title"
                    } else {
                        "Folder name"
                    });
                    ui.text_edit_singleline(&mut edit.title);
                    if let Some(track) = edit.track.as_ref().filter(|t| !t.is_video()) {
                        ui.label("Artist");
                        ui.text_edit_singleline(&mut edit.artist);
                        ui.label("Album");
                        ui.text_edit_singleline(&mut edit.album);
                        if let Some(from) = folders.iter().find(|f| f.id == track.folder_id) {
                            let mut destinations =
                                folders.iter().filter(|f| from.can_move_to(f)).peekable();
                            if destinations.peek().is_some() && !busy {
                                egui::ComboBox::from_id_salt("move-shared")
                                    .selected_text("Move song to…")
                                    .show_ui(ui, |ui| {
                                        for f in destinations {
                                            if ui.button(&f.name).clicked() {
                                                let path = format!("tracks/{}/move", track.id);
                                                write = Some((
                                                    Method::PATCH,
                                                    path,
                                                    json!({"targetFolderId": f.id}),
                                                ));
                                            }
                                        }
                                    });
                            }
                        }
                    }
                    if let Some(error) = &self.sharing.error {
                        ui.colored_label(DANGER, error);
                    }
                    ui.horizontal(|ui| {
                        if ui.button("Cancel").clicked() {
                            close = true;
                        }
                        if ui
                            .add_enabled(
                                !busy && !edit.title.trim().is_empty(),
                                Button::new("Save"),
                            )
                            .clicked()
                        {
                            write = if let Some(t) = &edit.track {
                                let mut body = json!({"title": edit.title});
                                if !t.is_video() {
                                    body["artist"] = json!(edit.artist);
                                    body["album"] = json!(edit.album);
                                }
                                Some((Method::PATCH, format!("tracks/{}", t.id), body))
                            } else {
                                let body = json!({"name": edit.title, "parentId": folder});
                                Some((Method::POST, "folders".to_owned(), body))
                            };
                        }
                    });
                    if busy {
                        ui.spinner();
                    } else if let Some((method, path, body)) = write {
                        let api = self.api.clone();
                        self.sharing.saving = run(&self.rt, async move {
                            api.shared_edit(method, &path, body).await
                        });
                    }
                }
            });
        if close || modal.should_close() {
            self.sharing.picker = None;
            self.sharing.edit = None;
        }
    }
}

fn shared_labels(ui: &Ui, rect: Rect, name: &str, user: &ShareUser, role: &str) {
    let at = rect.left_center() + vec2(64., 0.);
    clipped(
        ui.painter(),
        at - vec2(0., 10.),
        rect.width() - 145.,
        name,
        semibold(14.),
        INK_PRIMARY,
    );
    clipped(
        ui.painter(),
        at + vec2(0., 11.),
        rect.width() - 145.,
        &format!("{}   ·   {}", user.name, role_label(role)),
        FontId::proportional(12.),
        INK_MUTED,
    );
}

#[cfg(test)]
mod tests {
    use super::*;

    fn completed<T>(result: anyhow::Result<T>) -> Task<T> {
        let (tx, rx) = oneshot::channel();
        assert!(tx.send(result).is_ok());
        Some(rx)
    }

    #[tokio::test]
    async fn picker_retains_selections_after_paging_and_failed_save() {
        let ctx = egui::Context::default();
        crate::theme::apply_theme(&ctx);
        let mut app = FlixisxApp::with_config(&ctx, Handle::current(), AppConfig::default());
        app.sharing.available = true;
        app.open_share("folder", "music", "Test folder");
        let mut picker = app.sharing.picker.take().unwrap();
        picker.search_at = None;
        picker.access = completed(Ok(AccessList { grants: vec![] }));
        for id in ["one", "two"] {
            picker.directory = completed(Ok(Directory {
                users: vec![ShareUser {
                    id: id.into(),
                    handle: format!("fx-{id}"),
                    name: "Same name".into(),
                }],
                next_cursor: None,
            }));
            picker.poll(&mut app);
            picker.roles.insert(
                id.into(),
                if id == "one" { "viewer" } else { "editor" }.into(),
            );
        }
        assert_eq!(picker.people.len(), 2);
        picker.clear_selection = true;
        picker.access = completed(Err(anyhow::anyhow!("Server unavailable")));
        app.sharing.picker = Some(picker);
        for _ in 0..2 {
            let _ = ctx.run(Default::default(), |ctx| app.sharing_dialogs(ctx));
        }
        let mut picker = app.sharing.picker.take().unwrap();
        assert!(picker.error.is_some());
        assert_eq!(picker.roles["one"], "viewer");
        assert_eq!(picker.roles["two"], "editor");
        picker.clear_selection = true;
        picker.access = completed(Ok(AccessList { grants: vec![] }));
        picker.poll(&mut app);
        assert!(picker.roles.is_empty() && picker.error.is_none());
    }

    #[tokio::test]
    async fn losing_access_stops_shared_playback_and_preserves_owned_items() {
        let ctx = egui::Context::default();
        let mut app = FlixisxApp::with_config(&ctx, Handle::current(), AppConfig::default());
        app.config.token = Some("fixture".into());
        let shared = Arc::new(Track {
            id: "shared-song".into(),
            source: Some("shared".into()),
            ..Track::default()
        });
        let owned = Arc::new(Track {
            id: "owned".into(),
            ..Track::default()
        });
        app.queue.replace(vec![shared.clone(), owned.clone()]);
        app.current_track = Some(shared);
        app.tracks = vec![owned];
        app.sharing.loading = completed(Ok(Some(SharedLibrary::default())));
        app.poll_sharing(&ctx);
        assert!(app.current_track.is_none());
        assert_eq!(app.queue.entries().len(), 1);
        assert_eq!(app.queue.entries()[0].item.id, "owned");
        assert_eq!(app.tracks.len(), 1);
    }
}
