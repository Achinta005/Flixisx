use super::*;
use crate::api::{AUDIO_EXTENSIONS, VIDEO_EXTENSIONS};

#[derive(Clone)]
pub(super) enum Change {
    NewFolder(Option<String>),
    DeleteFolder(Folder),
    NewPlaylist(Vec<Item>),
    Add(Vec<Item>),
    Pick(String, Vec<Item>),
    Link(Item),
    Remove(Playlist, Item),
    NewCategory(Option<String>),
    CategorizeVideo(Item),
    OmitVideo(Item),
    RenameTrack(Item),
    MoveTrack(Item),
    DeleteTrack(Item),
}

pub(super) struct Editor {
    change: Change,
    name: String,
    query: String,
    target: Option<String>,
    focus: bool,
    error: Option<String>,
}
impl Editor {
    pub(super) fn new(change: Change) -> Self {
        Self {
            change,
            name: String::new(),
            query: String::new(),
            target: None,
            focus: true,
            error: None,
        }
    }
    pub(super) fn add(items: Vec<Item>) -> Self {
        Self::new(Change::Add(items))
    }
}

pub(super) enum EditResult {
    Linked(Item, String),
    Folder(Folder),
    Deleted(String),
    Playlist(Playlist, Option<String>),
    PlaylistChanged(String),
    LibraryChanged(&'static str),
    VideoOmitted(String),
}

impl FlixisxApp {
    pub(super) fn render_folders(&mut self, ui: &mut Ui) {
        let selected = self
            .folders
            .iter()
            .find(|f| Some(&f.id) == self.selected_folder.as_ref())
            .cloned();
        let toolbar = row(ui, 46.);
        let new = Rect::from_center_size(toolbar.right_center() - vec2(63., 0.), vec2(126., 32.));
        if self.action(ui, new, Icon::NewFolder, "New folder", false) {
            self.editor = Some(Editor::new(Change::NewFolder(self.selected_folder.clone())));
        }
        if self.action(
            ui,
            new.translate(vec2(-137., 0.)),
            Icon::Upload,
            "Upload songs",
            true,
        ) {
            self.pick_media_files();
        }
        if let Some(folder) = selected {
            let head = row(ui, 55.);
            let back = self.icon_button(
                ui,
                head.left_center() + vec2(16., 0.),
                Icon::Back,
                "Parent folder",
                INK_SOFT,
            );
            clipped(
                ui.painter(),
                head.left_center() + vec2(40., 0.),
                head.width() - 145.,
                &folder.name,
                display_font(20.),
                INK_PRIMARY,
            );
            self.share_button(
                ui,
                head.right_center() - vec2(71., 0.),
                "folder",
                &folder.id,
                &folder.name,
            );
            if back.clicked() {
                self.selected_folder = folder
                    .parent_id
                    .clone()
                    .filter(|id| self.folders.iter().any(|f| f.id == *id));
                self.search.clear();
            }
            if self
                .icon_button(
                    ui,
                    head.right_center() - vec2(17., 0.),
                    Icon::Trash,
                    "Delete folder",
                    INK_MUTED,
                )
                .clicked()
            {
                self.editor = Some(Editor::new(Change::DeleteFolder(folder)));
            }
        } else {
            text(
                ui.painter(),
                toolbar.left_center(),
                "Music folders",
                semibold(14.),
                INK_PRIMARY,
            );
        }
        let q = self.search.trim().to_lowercase();
        let mut children: Vec<_> = self
            .folders
            .iter()
            .filter(|f| f.kind.as_deref().unwrap_or("audio") == "audio")
            .filter(|f| {
                if !q.is_empty() {
                    return f.name.to_lowercase().contains(&q);
                }
                if let Some(id) = &self.selected_folder {
                    return f.parent_id.as_ref() == Some(id);
                }
                f.parent_id
                    .as_ref()
                    .is_none_or(|id| !self.folders.iter().any(|p| p.id == *id))
            })
            .cloned()
            .collect();
        children.sort_by_key(|f| f.name.to_lowercase());
        let list = if self.selected_folder.is_some() || !q.is_empty() {
            self.filtered_tracks()
        } else {
            Vec::new()
        };
        let id = ui
            .id()
            .with(("folders", &self.selected_folder, &self.search));
        vertical_scroll().id_salt(id).show(ui, |ui| {
            for folder in &children {
                let r = row(ui, 62.);
                if !ui.is_rect_visible(r) {
                    continue;
                }
                let res = hit(
                    ui,
                    Rect::from_min_max(r.min, r.max - vec2(104., 0.)),
                    &folder.name,
                );
                let p = ui.painter();
                if res.hovered() {
                    p.rect_filled(r, 8, BG_SURFACE);
                }
                let tile =
                    Rect::from_center_size(r.left_center() + vec2(26., 0.), Vec2::splat(42.));
                p.rect_filled(tile, 9, ACCENT.gamma_multiply(0.12));
                self.assets
                    .icon(p, Icon::Folder, tile.center(), 22., ACCENT_SOFT);
                clipped(
                    p,
                    tile.right_center() + vec2(14., -10.),
                    r.width() - 183.,
                    &folder.name,
                    semibold(14.),
                    INK_PRIMARY,
                );
                let n = folder.track_count.unwrap_or_else(|| {
                    self.tracks
                        .iter()
                        .filter(|t| t.folder_id == folder.id)
                        .count() as u64
                });
                text(
                    p,
                    tile.right_center() + vec2(14., 11.),
                    &count(n, "song"),
                    FontId::proportional(12.),
                    INK_MUTED,
                );
                self.share_button(
                    ui,
                    r.right_center() - vec2(71., 0.),
                    "folder",
                    &folder.id,
                    &folder.name,
                );
                if res.clicked() {
                    self.selected_folder = Some(folder.id.clone());
                    self.search.clear();
                }
                if self
                    .icon_button(
                        ui,
                        r.right_center() - vec2(17., 0.),
                        Icon::Trash,
                        "Delete folder",
                        INK_MUTED,
                    )
                    .clicked()
                {
                    self.editor = Some(Editor::new(Change::DeleteFolder(folder.clone())));
                }
            }
            let shared_folders: Vec<_> = if self.selected_folder.is_none() {
                self.sharing
                    .library
                    .folders
                    .iter()
                    .filter(|f| {
                        f.parent_id.is_none()
                            && (q.is_empty() || f.name.to_lowercase().contains(&q))
                    })
                    .cloned()
                    .collect()
            } else {
                Vec::new()
            };
            for folder in &shared_folders {
                let r = row(ui, 62.);
                if !ui.is_rect_visible(r) {
                    continue;
                }
                let res = hit(ui, r, &folder.name);
                let p = ui.painter();
                if res.hovered() {
                    p.rect_filled(r, 8, BG_SURFACE);
                }
                let tile =
                    Rect::from_center_size(r.left_center() + vec2(26., 0.), Vec2::splat(42.));
                p.rect_filled(tile, 9, ACCENT.gamma_multiply(0.12));
                self.assets
                    .icon(p, Icon::Folder, tile.center(), 22., ACCENT_SOFT);
                clipped(
                    p,
                    tile.right_center() + vec2(14., -10.),
                    r.width() - 120.,
                    &folder.name,
                    semibold(14.),
                    INK_PRIMARY,
                );
                let role = if folder.role == "editor" {
                    "Editor"
                } else {
                    "Viewer"
                };
                clipped(
                    p,
                    tile.right_center() + vec2(14., 11.),
                    r.width() - 120.,
                    &format!("{} · {}", folder.owner.name, role),
                    FontId::proportional(12.),
                    INK_MUTED,
                );
                self.assets
                    .icon(p, Icon::Artist, r.right_center() - vec2(17., 0.), 16., ACCENT_SOFT);
                if res.clicked() {
                    self.sharing.folder = Some(folder.id.clone());
                    self.tab = NavTab::Shared;
                    self.search.clear();
                }
            }
            if children.is_empty() && shared_folders.is_empty() && list.is_empty() {
                let hint = if !q.is_empty() {
                    "No matches."
                } else if self.selected_folder.is_none() {
                    "Create a folder to organise your music."
                } else {
                    "Drop audio files here or choose Upload songs."
                };
                self.empty(ui, Icon::Folder, hint);
            }
            for (i, track) in list.iter().enumerate() {
                let r = row(ui, 60.);
                if ui.is_rect_visible(r) && self.track_row(ui, r, track, i) {
                    self.play_list(list.clone(), i);
                }
            }
        });
    }

    pub(super) fn pick_media_files(&mut self) {
        if let Some(upload) = &mut self.upload {
            upload.show_details();
            return;
        }
        let mode = self.mode;
        let tx = self.tx.clone();
        self.rt.spawn(async move {
            let (kind, types) = match mode {
                AppMode::Movies => ("Videos", VIDEO_EXTENSIONS),
                AppMode::Music => ("Audio", AUDIO_EXTENSIONS),
            };
            if let Some(files) = rfd::AsyncFileDialog::new()
                .add_filter(kind, types)
                .pick_files()
                .await
            {
                let paths = files.into_iter().map(|f| f.path().to_owned()).collect();
                let _ = tx.send(AppEvent::Files(mode, paths));
            }
        });
    }

    pub(super) fn files_selected(&mut self, paths: Vec<PathBuf>) {
        if paths.is_empty() || self.write_job.is_some() {
            return;
        }
        let (types, hint) = match self.mode {
            AppMode::Music => (
                AUDIO_EXTENSIONS,
                "Choose supported audio files, such as MP3, FLAC or M4A.",
            ),
            AppMode::Movies => (
                VIDEO_EXTENSIONS,
                "Choose supported video files, such as MP4, MKV or WebM.",
            ),
        };
        if paths.iter().any(|p| {
            !p.extension()
                .and_then(|e| e.to_str())
                .is_some_and(|ext| types.iter().any(|e| e.eq_ignore_ascii_case(ext)))
        }) {
            self.status_toast = Some(hint.into());
            return;
        }
        self.status_toast = None;
        if self.mode == AppMode::Music
            && !self
                .folders
                .iter()
                .any(|f| f.kind.as_deref() != Some("video"))
        {
            self.status_toast = Some("Create a music folder before uploading songs.".into());
            return;
        }
        if let Some(upload) = &mut self.upload {
            upload.show_details();
            return;
        }
        self.upload = Some(uploads::Upload::new(
            self.mode,
            paths,
            self.selected_upload_folder(),
        ));
    }

    pub(super) fn render_editor(&mut self, ctx: &egui::Context) {
        if self.editor.is_none() && self.write_job.is_none() {
            let files = ctx.input(|i| {
                i.raw
                    .dropped_files
                    .iter()
                    .filter_map(|f| f.path.clone())
                    .collect::<Vec<_>>()
            });
            if !files.is_empty() {
                self.files_selected(files);
            }
        }
        if let Some((msg, when)) = &self.notice {
            if when.elapsed() < Duration::from_secs(4) {
                egui::Area::new("confirmation".into())
                    .anchor(Align2::CENTER_BOTTOM, vec2(0., -110.))
                    .show(ctx, |ui| {
                        Frame::new()
                            .fill(BG_HIGH)
                            .inner_margin(Margin::symmetric(16, 12))
                            .corner_radius(10)
                            .show(ui, |ui| {
                                ui.label(RichText::new(msg).font(semibold(13.)));
                            });
                    });
            }
        }
        let Some(mut edit) = self.editor.take() else {
            self.render_upload(ctx);
            return;
        };
        let busy = self.write_job.is_some();
        let mut cancel = false;
        let mut submit = false;
        let mut create = false;
        let frame = Frame::new()
            .fill(BG_SURFACE)
            .corner_radius(16)
            .inner_margin(Margin::same(24))
            .stroke(Stroke::new(1.0_f32, BORDER));
        let id = egui::Id::new("library-edit");
        let dialog = egui::Modal::new(id)
            .area(egui::Modal::default_area(id).fade_in(false))
            .backdrop_color(Color32::from_black_alpha(160))
            .frame(frame);
        let modal = dialog.show(ctx, |ui| {
            ui.set_width(375.);
            ui.spacing_mut().item_spacing.y = 12.;
            let (heading, button) = match &edit.change {
                Change::NewFolder(_) => ("New folder", "Create folder"),
                Change::DeleteFolder(f) if f.kind.as_deref() == Some("video") => ("Delete category?", "Delete category"),
                Change::DeleteFolder(_) => ("Delete folder?", "Delete folder"),
                Change::NewPlaylist(_) => ("New playlist", "Create playlist"),
                Change::Add(_) => ("Add to playlist", "Add"),
                Change::Link(_) => ("Link library copy","Link and play"),
                Change::Pick(..) => ("Add songs", "Add to playlist"),
                Change::Remove(_, _) => ("Remove from playlist?", "Remove"),
                Change::NewCategory(Some(_)) => ("New subcategory", "Create subcategory"),
                Change::NewCategory(None) => ("New category", "Create category"),
                Change::CategorizeVideo(_) => ("Set category", "Save category"),
                Change::OmitVideo(_) => ("Omit video?", "Omit video"),
                Change::RenameTrack(track) if !track.is_video() => ("Rename song", "Save"),
                Change::MoveTrack(track) if !track.is_video() => ("Move song", "Move"),
                Change::DeleteTrack(track) if !track.is_video() => ("Delete song?", "Delete song"),
                Change::RenameTrack(_) => ("Rename video", "Save"),
                Change::MoveTrack(_) => ("Move video", "Move"),
                Change::DeleteTrack(_) => ("Delete video?", "Delete video"),
            };
            ui.label(RichText::new(heading).font(display_font(22.)));
            let mut valid = true;
            ui.add_enabled_ui(!busy, |ui| match &mut edit.change {
                Change::NewFolder(_) | Change::NewPlaylist(_) => {
                    let placeholder = if matches!(edit.change, Change::NewFolder(_)) {
                        "Folder name"
                    } else {
                        "Playlist name"
                    };
                    let input = ui.add(
                        TextEdit::singleline(&mut edit.name)
                            .hint_text(placeholder)
                            .desired_width(f32::INFINITY)
                            .margin(Margin::symmetric(12, 11))
                            .char_limit(160),
                    );
                    if edit.focus {
                        input.request_focus();
                        edit.focus = false;
                    }
                    valid = !edit.name.trim().is_empty();
                    submit = input.lost_focus() && ui.input(|i| i.key_pressed(egui::Key::Enter));
                    if let Change::NewPlaylist(selected)=&mut edit.change{
                        self.pick_songs(ui,&mut edit.query,selected,false,&mut edit.focus);
                    }
                }
                Change::DeleteFolder(f) => {
                    ui.add(egui::Label::new(RichText::new(&f.name).strong()).truncate()).on_hover_text(&f.name);
                    let mut ids = std::collections::HashSet::from([f.id.as_str()]);
                    loop {
                        let n = ids.len();
                        for child in &self.folders {
                            if child.parent_id.as_deref().is_some_and(|id|ids.contains(id)) {
                                ids.insert(&child.id);
                            }
                        }
                        if n == ids.len() { break; }
                    }
                    let (videos, songs) = self.tracks.iter().filter(|t|ids.contains(t.folder_id.as_str()))
                        .fold((0,0), |(v,s),t| if t.is_video() {(v+1,s)} else {(v,s+1)});
                    let video = f.kind.as_deref() == Some("video");
                    let mut details = vec![count(if video {videos}else{songs},if video {"video"}else{"song"})];
                    if ids.len() > 1 {
                        let n=ids.len()-1;
                        details.push(if video {format!("{n} {}",if n==1 {"subcategory"}else{"subcategories"})}else{count(n as u64,"subfolder")});
                    }
                    ui.label(RichText::new(details.join("   ·   ")).color(INK_MUTED));
                    if video || videos > 0 {
                        ui.label(RichText::new("Videos from this category and its subcategories will return to Uncategorized.").color(DANGER));
                    }
                    if !video || songs > 0 {
                        ui.label(RichText::new("This permanently removes all songs in this folder and its subfolders from your music storage, except files still in use elsewhere.").color(DANGER));
                    }
                }
                Change::Remove(p, t) => {
                    ui.label(format!(
                        "Remove “{}” from “{}”? The original file stays in your library.",
                        title(t),
                        p.name
                    ));
                }
                Change::Link(entry)=>{
                    self.choose_copy(ui,entry,&mut edit.query,&mut edit.target);
                    valid=edit.target.is_some();
                }
                Change::Pick(_, selected) => {
                    self.pick_songs(ui,&mut edit.query,selected,true,&mut edit.focus);
                    valid = !selected.is_empty();
                }
                Change::Add(items) => {
                    ui.label(
                        RichText::new(if items.len() == 1 {
                            title(&items[0]).to_string()
                        } else {
                            count(items.len() as u64, "song")
                        })
                        .color(INK_SOFT),
                    );
                    if ui.button("+  New playlist").clicked() {
                        create = true;
                    }
                    vertical_scroll().max_height(215.).show(ui, |ui| {
                        for p in &self.playlists {
                            if ui
                                .selectable_label(edit.target.as_deref() == Some(&p.id), &p.name)
                                .clicked()
                            {
                                edit.target = Some(p.id.clone());
                            }
                        }
                    });
                    valid = edit.target.is_some();
                }
                Change::NewCategory(parent) => {
                    if let Some(id) = parent {
                        ui.label(RichText::new(self.video_category_path(id)).color(ACCENT_SOFT));
                    }
                    let input = ui.add(TextEdit::singleline(&mut edit.name).hint_text("Category name")
                        .desired_width(f32::INFINITY).margin(Margin::symmetric(12, 11)).char_limit(120));
                    if edit.focus {
                        input.request_focus();
                        edit.focus = false;
                    }
                    valid = !edit.name.trim().is_empty();
                    submit = input.lost_focus() && ui.input(|i| i.key_pressed(egui::Key::Enter));
                }
                Change::CategorizeVideo(video) => {
                    ui.add(egui::Label::new(&video.title).truncate());
                    if edit.focus {
                        edit.target = (!video.folder_id.is_empty()).then(|| video.folder_id.clone());
                        edit.focus = false;
                    }
                    let choices = self.video_category_choices();
                    let current = choices.iter().find(|(id, _)| Some(id) == edit.target.as_ref())
                        .map_or("Uncategorized", |(_, path)| path);
                    egui::ComboBox::from_id_salt("video-category").width(ui.available_width()).truncate()
                        .selected_text(current).show_ui(ui, |ui| {
                            ui.selectable_value(&mut edit.target, None, "Uncategorized");
                            for (id, path) in &choices {
                                ui.selectable_value(&mut edit.target, Some(id.clone()), path);
                            }
                        });
                    valid = edit.target.as_deref().unwrap_or_default() != video.folder_id;
                    if choices.is_empty() {
                        ui.label(RichText::new("Create a category in Movies → Explore.").color(INK_MUTED));
                    }
                }
                Change::OmitVideo(video) => {
                    ui.add(egui::Label::new(RichText::new(&video.title).strong()).truncate());
                    ui.label("This video is hidden from Movies and future syncs. Its file stays in Google Drive.");
                }
                Change::RenameTrack(track) => {
                    if edit.focus {
                        edit.name.clone_from(&track.title);
                    }
                    let input = ui.add(TextEdit::singleline(&mut edit.name)
                        .char_limit(250).desired_width(f32::INFINITY).margin(Margin::symmetric(12, 10)));
                    if edit.focus {
                        input.request_focus();
                        edit.focus = false;
                    }
                    valid = !edit.name.trim().is_empty() && edit.name.trim() != track.title;
                    submit = input.lost_focus() && ui.input(|i| i.key_pressed(egui::Key::Enter));
                }
                Change::MoveTrack(track) => {
                    ui.add(egui::Label::new(&track.title).truncate());
                    let options: Vec<_> = self.folders.iter()
                        .filter(|f| (f.kind.as_deref() == Some("video")) == track.is_video() && f.id != track.folder_id)
                        .collect();
                    if options.is_empty() {
                        ui.label(if track.is_video() { "Create another category before moving this video." } else { "Create another folder before moving this song." });
                    } else {
                        egui::ComboBox::from_id_salt("move-track")
                            .width(ui.available_width())
                            .truncate()
                            .selected_text(options.iter()
                                .find(|f| Some(&f.id) == edit.target.as_ref())
                                .map_or(if track.is_video() { "Choose category" } else { "Choose folder" }, |f| f.name.as_str()))
                            .show_ui(ui, |ui| {
                                for f in &options {
                                    ui.selectable_value(&mut edit.target, Some(f.id.clone()), &f.name);
                                }
                            });
                    }
                    valid = options.iter().any(|f| Some(&f.id) == edit.target.as_ref());
                }
                Change::DeleteTrack(track) => {
                    ui.add(egui::Label::new(&track.title).truncate()).on_hover_text(&track.title);
                    if track.is_video() {
                        ui.label(RichText::new("This removes the video from Flixisx and permanently deletes it from your connected Google Drive.").color(DANGER));
                    } else {
                        ui.label("This removes the song from your library and playlists. The stored file is permanently deleted unless another track uses it.");
                    }
                }
            });
            if let Some(msg) = &edit.error {
                ui.label(RichText::new(msg).color(DANGER));
            }
            if busy {
                ui.spinner();
            } else {
                ui.horizontal(|ui| {
                    if ui.button("Cancel").clicked() {
                        cancel = true;
                    }
                    ui.with_layout(Layout::right_to_left(Align::Center), |ui| {
                        let danger =
                            matches!(edit.change, Change::Remove(..) | Change::DeleteFolder(_) | Change::DeleteTrack(_) | Change::OmitVideo(_));
                        let button =
                            Button::new(RichText::new(button).font(semibold(13.)).color(BG_CHROME))
                                .fill(if danger { DANGER } else { ACCENT });
                        submit |= ui.add_enabled(valid, button).clicked();
                    });
                });
            }
            submit &= valid && !busy;
        });
        if !busy && (cancel || modal.should_close()) {
            self.discovery.close_picker();
            return;
        }
        if create {
            if let Change::Add(items) = edit.change {
                self.editor = Some(Editor::new(Change::NewPlaylist(items)));
            }
            return;
        }
        if submit {
            edit.error = None;
            let task = edit.change.clone();
            let target = edit.target.clone().unwrap_or_default();
            let name = edit.name.trim().to_string();
            let tx = self.tx.clone();
            let api = self.api.clone();
            self.write_job = Some(self.rt.spawn(async move {
                let result = task
                    .commit(api, &target, &name)
                    .await
                    .map_err(|e| e.to_string());
                let _ = tx.send(AppEvent::Written(result));
            }));
        }
        self.editor = Some(edit);
    }

    fn pick_songs(
        &mut self,
        ui: &mut Ui,
        query: &mut String,
        selected: &mut Vec<Item>,
        existing: bool,
        focus: &mut bool,
    ) {
        let input = ui.add(
            TextEdit::singleline(query)
                .hint_text("Search library and YouTube songs")
                .desired_width(f32::INFINITY)
                .margin(Margin::symmetric(12, 10)),
        );
        if *focus {
            input.request_focus();
            *focus = false;
        }
        let q = query.trim().to_lowercase();
        let mut results = self.results(Kind::Song, query, true);
        let present: std::collections::HashSet<_> = self
            .playlist_items
            .iter()
            .filter(|_| existing)
            .flatten()
            .map(|t| taste::song_key(t))
            .collect();
        let matching = |t: &&Item| {
            !t.is_video()
                && (q.is_empty()
                    || [&t.title, &t.artist, &t.album]
                        .iter()
                        .any(|s| s.to_lowercase().contains(&q)))
        };
        // Preserve row order when a song is checked. Retain picks from earlier searches.
        let songs = taste::unique_songs(
            self.tracks
                .iter()
                .filter(matching)
                .cloned()
                .chain(results.songs.drain(..))
                .chain(selected.iter().filter(matching).cloned())
                .filter(|t| !present.contains(taste::song_key(t))),
        );
        // Keep the search field and checkboxes stationary as remote results arrive.
        ui.spacing_mut().item_spacing.y = 3.;
        vertical_scroll()
            .id_salt(("pick", &q))
            .auto_shrink([false, false])
            .max_height(if existing { 249. } else { 199. })
            .show_rows(ui, 47., songs.len().max(1), |ui, rows| {
                if songs.is_empty() {
                    let hint = if results.busy {
                        "Searching YouTube…"
                    } else if q.is_empty() {
                        "Type a title to find songs on YouTube."
                    } else {
                        "No matching songs."
                    };
                    let r = row(ui, 47.);
                    text(
                        ui.painter(),
                        r.left_center(),
                        hint,
                        FontId::proportional(13.),
                        INK_MUTED,
                    );
                    return;
                }
                for i in rows {
                    let song = &songs[i];
                    let index = selected
                        .iter()
                        .position(|t| taste::song_key(t) == taste::song_key(song));
                    let r = row(ui, 47.);
                    let response = hit(ui, r, title(song));
                    let p = ui.painter();
                    if index.is_some() {
                        p.rect_filled(r, 8, ACCENT.gamma_multiply(0.12));
                    } else if response.hovered() {
                        p.rect_filled(r, 8, BG_HIGH);
                    }
                    let art =
                        Rect::from_center_size(r.left_center() + vec2(23., 0.), Vec2::splat(34.));
                    self.cover(p, art, song, 5);
                    if song.youtube_id().is_some() {
                        let center = art.right_bottom() - vec2(5., 5.);
                        p.circle_filled(center, 9., BG_CHROME);
                        self.assets.icon(p, Icon::Youtube, center, 14., ACCENT);
                    }
                    let at = art.right_center() + vec2(10., 0.);
                    clipped(
                        p,
                        at - vec2(0., 9.),
                        r.width() - 91.,
                        title(song),
                        semibold(13.),
                        INK_PRIMARY,
                    );
                    clipped(
                        p,
                        at + vec2(0., 9.),
                        r.width() - 91.,
                        artist(song),
                        FontId::proportional(11.),
                        INK_MUTED,
                    );
                    let center = r.right_center() - vec2(18., 0.);
                    if index.is_some() {
                        p.circle_filled(center, 9., ACCENT);
                        let tick = [
                            center + vec2(-4., 0.),
                            center + vec2(-1., 3.),
                            center + vec2(4., -3.),
                        ];
                        p.add(egui::Shape::line(
                            tick.to_vec(),
                            Stroke::new(1.8_f32, BG_CHROME),
                        ));
                    } else {
                        p.circle_stroke(center, 8., Stroke::new(1.3_f32, INK_DIM));
                    }
                    if response.clicked() {
                        if let Some(n) = index {
                            selected.remove(n);
                        } else {
                            selected.push(song.clone());
                        }
                    }
                }
            });
        ui.horizontal(|ui| {
            ui.label(RichText::new(format!("{} selected", selected.len())).color(INK_SOFT));
            if results.busy {
                ui.spinner();
            }
            if results.error.is_some() && ui.small_button("Retry YouTube").clicked() {
                self.retry(Kind::Song, true);
            }
            if !selected.is_empty() && ui.small_button("Clear selection").clicked() {
                selected.clear();
            }
        });
    }

    pub(super) fn finish_write(&mut self, result: Result<EditResult, String>) {
        self.write_job = None;
        let change = match result {
            Ok(change) => change,
            Err(msg) => {
                if let Some(edit) = &mut self.editor {
                    edit.error = Some(msg);
                }
                return;
            }
        };
        self.editor = None;
        self.discovery.close_picker();
        let message = match change {
            EditResult::Linked(entry, id) => {
                if let Some(key) = entry.youtube_id() {
                    let epoch = self.queue.current_epoch();
                    self.config.library_links.insert(key.to_string(), id);
                    self.save_config();
                    if let Some(pending) = self
                        .queue
                        .entries()
                        .iter()
                        .position(|e| e.item.id == entry.id)
                        .and_then(|idx| {
                            let occ = self.queue.entries()[idx].occurrence_id;
                            self.queue.take_matching_pending(epoch, occ)
                        })
                    {
                        self.play_queue_index(pending.index);
                    } else {
                        self.play_list(vec![entry], 0);
                    }
                }
                return;
            }
            EditResult::Folder(f) => {
                let video = f.kind.as_deref() == Some("video");
                if self.tab != NavTab::Manage {
                    self.navigate(NavTab::Library);
                    if !video { self.library_view = LibraryView::Folders; }
                }
                self.search.clear();
                self.selected_folder = Some(f.id.clone());
                self.folders.push(f);
                if video { "Category created" } else { "Folder created" }.to_owned()
            }
            EditResult::Deleted(id) => {
                if self.selected_folder.as_deref() == Some(&id) {
                    self.selected_folder = self
                        .folders
                        .iter()
                        .find(|f| f.id == id)
                        .and_then(|f| f.parent_id.clone());
                }
                let video = self
                    .folders
                    .iter()
                    .any(|f| f.id == id && f.kind.as_deref() == Some("video"));
                self.folders.retain(|f| f.id != id);
                if video {
                    "Category removed from library".into()
                } else {
                    "Folder deleted".into()
                }
            }
            EditResult::Playlist(p, warning) => {
                self.playlists.push(p.clone());
                self.open_playlist(p);
                warning.unwrap_or_else(|| "Playlist created".into())
            }
            EditResult::PlaylistChanged(id) => {
                if let Some(p) = self.playlist.clone().filter(|p| p.id == id) {
                    self.open_playlist(p);
                }
                "Playlist updated".into()
            }
            EditResult::LibraryChanged(message) => message.to_owned(),
            EditResult::VideoOmitted(id) => {
                self.tracks.retain(|track| track.id != id);
                self.favourites.retain(|track| track.id != id);
                "Video omitted".to_owned()
            }
        };
        self.notice = Some((message, Instant::now()));
        self.refresh_library();
    }
}

impl Change {
    async fn commit(
        self,
        api: FlixisxApi,
        target: &str,
        name: &str,
    ) -> anyhow::Result<EditResult> {
        Ok(match self {
            Change::NewFolder(parent) => {
                EditResult::Folder(api.create_folder(name, parent.as_deref()).await?)
            }
            Change::DeleteFolder(f) => {
                api.delete_folder(&f.id).await?;
                EditResult::Deleted(f.id)
            }
            Change::NewPlaylist(items) => {
                let p = api.create_playlist(name).await?;
                let mut warning = None;
                if !items.is_empty() && api.add_to_playlist(&p.id, &items).await.is_err() {
                    warning = Some("Playlist created, but adding songs failed.".into());
                }
                EditResult::Playlist(p, warning)
            }
            Change::Add(items) => {
                api.add_to_playlist(target, &items).await?;
                EditResult::PlaylistChanged(target.to_owned())
            }
            Change::Link(entry) => EditResult::Linked(entry, target.to_owned()),
            Change::Pick(id, items) => {
                api.add_to_playlist(&id, &items).await?;
                EditResult::PlaylistChanged(id)
            }
            Change::Remove(p, t) => {
                api.remove_from_playlist(&p.id, &t).await?;
                EditResult::PlaylistChanged(p.id)
            }
            Change::NewCategory(parent) => EditResult::Folder(api.create_video_category(name, parent.as_deref()).await?),
            Change::CategorizeVideo(track) => {
                api.categorize_video(&track.id, (!target.is_empty()).then_some(target)).await?;
                EditResult::LibraryChanged("Category saved")
            }
            Change::OmitVideo(track) => {
                api.omit_video(&track.id).await?;
                EditResult::VideoOmitted(track.id.clone())
            }
            Change::RenameTrack(track) => {
                api.rename_track(&track, name).await?;
                EditResult::LibraryChanged(if track.is_video() {
                    "Video renamed"
                } else {
                    "Song renamed"
                })
            }
            Change::MoveTrack(track) => {
                api.move_track(&track.id, target).await?;
                EditResult::LibraryChanged(if track.is_video() {
                    "Video moved"
                } else {
                    "Song moved"
                })
            }
            Change::DeleteTrack(track) => {
                api.delete_track(&track.id).await?;
                EditResult::LibraryChanged(if track.is_video() {
                    "Video removed from library"
                } else {
                    "Song deleted"
                })
            }
        })
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[tokio::test]
    async fn music_management_filters_uploads_and_delete_dialogs_cancel_without_writes() {
        let ctx = egui::Context::default();
        crate::theme::apply_theme(&ctx);
        let mut app = FlixisxApp::with_config(&ctx, Handle::current(), AppConfig::default());
        app.navigate(NavTab::Manage);
        let folder = Folder {
            id: "f".into(),
            name: "Albums".into(),
            kind: Some("audio".into()),
            parent_id: None,
            track_count: None,
        };
        app.folders.push(folder.clone());
        let song = Arc::new(Track {
            id: "one".into(),
            title: "One".into(),
            folder_id: "f".into(),
            ..Default::default()
        });
        let video = Arc::new(Track {
            id: "two".into(),
            mime_type: "video/mp4".into(),
            ..Default::default()
        });
        let yt = Arc::new(Track {
            id: "youtube:123456789ab".into(),
            ..Default::default()
        });
        app.tracks = vec![song.clone(), video.clone(), yt];
        assert_eq!(app.filtered_tracks().len(), 1);
        assert_eq!(app.filtered_tracks()[0].id, "one");
        app.selected_folder = Some(folder.id.clone());
        app.files_selected(vec!["test.mkv".into()]);
        assert!(app.upload.is_none());
        app.files_selected(vec!["test.FLAC".into()]);
        assert_eq!(app.upload.take().unwrap().folder.as_deref(), Some("f"));
        for change in [
            Change::DeleteTrack(song),
            Change::DeleteTrack(video),
            Change::DeleteFolder(Folder {
                kind: Some("video".into()),
                ..folder.clone()
            }),
            Change::DeleteFolder(folder),
        ] {
            app.editor = Some(Editor::new(change));
            for _ in 0..2 {
                let _ = ctx.run(Default::default(), |ctx| app.render_editor(ctx));
                assert!(app.editor.is_some() && app.write_job.is_none());
            }
            let mut raw = egui::RawInput::default();
            raw.events.push(egui::Event::Key {
                key: egui::Key::Escape,
                physical_key: None,
                pressed: true,
                repeat: false,
                modifiers: Default::default(),
            });
            let _ = ctx.run(raw, |ctx| app.render_editor(ctx));
            assert!(app.editor.is_none() && app.write_job.is_none());
        }
        assert_eq!(app.tracks.len(), 3);
        assert_eq!(app.folders.len(), 1);
    }
}
