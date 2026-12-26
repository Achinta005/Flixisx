use super::*;
use anyhow::{Context, Result};

pub(super) enum Dialog {
    SignOut,
    ClearArt,
    ClearOffline,
    UnlinkYoutube,
    UnlinkDrive(String, String),
    Pair(&'static str),
    Upload,
    Folders(Picker),
    Info,
}

pub(super) struct Picker {
    drive: String,
    path: Vec<DriveFolder>,
    selected: Vec<DriveFolder>,
    children: Load<Vec<DriveFolder>>,
}

impl Picker {
    fn show(&mut self, ui: &mut Ui, app: &FlixisxApp) {
        ui.label("Select the Drive locations that contain your video categories.");
        ui.horizontal(|ui| {
            if ui
                .add_enabled(!self.path.is_empty(), Button::new("Back"))
                .clicked()
            {
                self.path.pop();
                self.children = Load::Idle;
            }
            ui.add(egui::Label::new(self.path.last().map_or("My Drive", |f| &f.name)).truncate());
        });
        let api = app.api.clone();
        let connection = self.drive.clone();
        let parent = self.path.last().map_or("root", |p| &p.id).to_owned();
        let mut next = None;
        if let Some(children) = self.children.show(ui, app, async move {
            api.drive_folders(&connection, &parent).await
        }) {
            if children.is_empty() {
                ui.label("No subfolders here.");
            }
            vertical_scroll()
                .max_height(185.)
                .id_salt(&self.drive)
                .show(ui, |ui| {
                    for folder in children {
                        ui.horizontal(|ui| {
                            let mut checked = self.selected.iter().any(|f| f.id == folder.id);
                            if ui.checkbox(&mut checked, "").changed() {
                                if checked {
                                    self.selected.push(folder.clone())
                                } else {
                                    self.selected.retain(|f| f.id != folder.id)
                                }
                            }
                            if ui.add(egui::Button::new(&folder.name).truncate()).clicked() {
                                next = Some(folder.clone());
                            }
                        });
                    }
                });
        }
        if let Some(folder) = next {
            self.path.push(folder);
            self.children = Load::Idle;
        }
        let names = self
            .selected
            .iter()
            .map(|f| f.name.as_str())
            .collect::<Vec<_>>()
            .join(", ");
        ui.add(egui::Label::new(format!("Selected ({})  {names}", self.selected.len())).truncate())
            .on_hover_text(names);
        ui.label(
            RichText::new(
                "Videos in unchecked locations leave the library. The files stay in Drive.",
            )
            .color(INK_MUTED),
        );
    }
}

impl Settings {
    fn write(
        &mut self,
        app: &FlixisxApp,
        work: impl std::future::Future<Output = Result<()>> + Send + 'static,
        message: &'static str,
    ) {
        if self.busy {
            return;
        }
        self.busy = true;
        let tx = app.tx.clone();
        app.rt.spawn(async move {
            let result = work
                .await
                .map(|_| message.to_string())
                .map_err(|e| e.to_string());
            let _ = tx.send(AppEvent::SettingsSaved(result));
        });
    }

    pub(super) fn drive_card(&mut self, ui: &mut Ui, app: &FlixisxApp) {
        card(ui, "Google Drive storage", |ui| {
            let api = app.api.clone();
            let connections = self
                .drives
                .show(ui, app, async move { api.drives().await })
                .cloned();
            if let Some(drives) = connections {
                for drive in drives {
                    let roots = drive.roots.as_deref().unwrap_or_default();
                    let status = if drive.needs_reconnect {
                        "Reconnect required"
                    } else if drive.can_upload {
                        "Uploads enabled"
                    } else {
                        "Read only"
                    };
                    entry(
                        ui,
                        app,
                        Icon::Folder,
                        drive.label(),
                        &format!(
                            "{}   ·   {}   ·   {status}",
                            count(roots.len() as u64, "location"),
                            count(drive.videos, "video")
                        ),
                        "",
                    );
                    if let Some(used) = drive.quota.as_ref().and_then(|q| q.usage) {
                        let mut info = format!("{} used", format_size(used));
                        if let Some(limit) = drive
                            .quota
                            .as_ref()
                            .and_then(|q| q.limit)
                            .filter(|n| *n > 0)
                        {
                            ui.add(
                                egui::ProgressBar::new(used as f32 / limit as f32)
                                    .desired_height(6.)
                                    .fill(ACCENT),
                            );
                            info.push_str(&format!(
                                "   ·   {} free of {}",
                                format_size(limit.saturating_sub(used)),
                                format_size(limit)
                            ));
                        }
                        ui.label(RichText::new(info).color(INK_MUTED));
                    }
                    if let Some(sync) = &drive.last_sync {
                        if let Some(error) = sync["error"].as_str().filter(|s| !s.is_empty()) {
                            ui.label(RichText::new(error).color(DANGER));
                        } else if let Some(added) = sync["added"].as_u64() {
                            ui.label(format!(
                                "Last sync   ·   {added} added   ·   {} removed",
                                sync["removed"].as_u64().unwrap_or(0)
                            ));
                        }
                    }
                    ui.add_enabled_ui(!self.busy, |ui| {
                        ui.horizontal_wrapped(|ui| {
                            if drive.needs_reconnect || !drive.can_upload {
                                if ui
                                    .button(if drive.needs_reconnect {
                                        "Reconnect"
                                    } else {
                                        "Allow uploads"
                                    })
                                    .clicked()
                                {
                                    self.dialog = Some(Dialog::Pair("Google Drive"));
                                }
                            }
                            if !drive.needs_reconnect {
                                if ui.button("Manage folders").clicked() {
                                    self.dialog = Some(Dialog::Folders(Picker {
                                        drive: drive.id.clone(),
                                        path: Vec::new(),
                                        selected: roots.to_vec(),
                                        children: Load::Idle,
                                    }));
                                }
                                if ui
                                    .add_enabled(
                                        !drive.syncing,
                                        Button::new(if drive.syncing {
                                            "Syncing…"
                                        } else {
                                            "Sync"
                                        }),
                                    )
                                    .clicked()
                                {
                                    let id = drive.id.clone();
                                    let api = app.api.clone();
                                    self.write(
                                        app,
                                        async move { api.sync_drive(&id).await },
                                        "Drive sync requested",
                                    );
                                }
                            }
                            if ui
                                .button(RichText::new("Disconnect").color(DANGER))
                                .clicked()
                            {
                                self.dialog = Some(Dialog::UnlinkDrive(
                                    drive.id.clone(),
                                    drive.label().to_owned(),
                                ));
                            }
                        })
                    });
                    divider(ui);
                }
            }
            if self.busy {
                ui.spinner();
            }
            if entry(
                ui,
                app,
                Icon::Plus,
                "Add Google Drive",
                "Connect an account for video storage and uploads",
                "Connect",
            ) {
                self.dialog = Some(Dialog::Pair("Google Drive"));
            }
        });
    }

    pub(super) fn about(&mut self, ui: &mut Ui, app: &mut FlixisxApp, response: Option<u128>) {
        card(ui, "Updates & about", |ui| {
            let installed = env!("CARGO_PKG_VERSION");
            let mut status = format!("Flixisx Desktop {installed}");
            let mut release = None;
            if self.checking {
                if let Some(found) = self.release.show(ui, app, check_release()) {
                    if let Some(update) = found {
                        status = format!("{} available   ·   Installed {installed}", update.tag);
                        release = Some(update.url.clone());
                    } else {
                        status.push_str("   ·   No newer desktop build found");
                    }
                }
            }
            if entry(
                ui,
                app,
                Icon::Refresh,
                "App updates",
                &status,
                if release.is_some() {
                    "Update now"
                } else {
                    "Check for updates"
                },
            ) {
                if let Some(url) = release {
                    if cfg!(target_os = "linux") || cfg!(target_os = "windows") {
                        let ctx = ui.ctx().clone();
                        app.rt.spawn(async move {
                            match download_and_install_release(&url).await {
                                Ok(msg) => eprintln!("{msg}"),
                                Err(err) => {
                                    eprintln!("Update failed: {err}");
                                    ctx.open_url(egui::OpenUrl::new_tab(url));
                                }
                            }
                        });
                    } else {
                        ui.ctx().open_url(egui::OpenUrl::new_tab(url));
                    }
                } else {
                    self.checking = true;
                    self.release = Load::Idle;
                }
            }
            divider(ui);
            let server_state = if app.library_offline {
                "Offline".into()
            } else if let Some(ms) = response {
                format!("Connected   ·   {ms} ms")
            } else if app.loading {
                "Syncing…".into()
            } else {
                "Connected".into()
            };
            if entry(
                ui,
                app,
                Icon::Link,
                "Server",
                &server_state,
                "Test connection",
            ) {
                self.refresh();
                app.refresh_library();
            }
            forms::input(
                ui,
                "Server URL",
                "https://server.achinta.me",
                &mut app.server_input,
            );
            if ui.button("Save URL").clicked() {
                let server = app.server_input.trim().trim_end_matches('/');
                if !reqwest::Url::parse(server)
                    .is_ok_and(|u| matches!(u.scheme(), "http" | "https") && u.has_host())
                {
                    app.status_toast = Some("Enter a valid server URL.".into());
                } else if server != app.config.server_url.trim_end_matches('/') {
                    app.config.server_url = server.to_string();
                    app.sign_out();
                } else {
                    app.refresh_library();
                }
            }
            divider(ui);
            if entry(
                ui,
                app,
                Icon::Settings,
                "App info",
                &format!(
                    "Flixisx {installed}   ·   {} {}",
                    std::env::consts::OS,
                    std::env::consts::ARCH
                ),
                "Details",
            ) {
                self.dialog = Some(Dialog::Info);
            }
        });
    }

    pub(super) fn show_dialog(&mut self, ctx: &egui::Context, app: &mut FlixisxApp) {
        let Some(mut dialog) = self.dialog.take() else {
            return;
        };
        let mut accept = false;
        let mut cancel = false;
        let modal = egui::Modal::new(egui::Id::new("settings-dialog"))
            .frame(Frame::new().fill(BG_SURFACE).corner_radius(16).stroke(Stroke::new(1_f32,BORDER)).inner_margin(Margin::same(24)))
            .show(ctx, |ui| {
                ui.set_width(390.);
                ui.spacing_mut().item_spacing = vec2(10.,14.);
                let (title, label, text, danger) = match &dialog {
                    Dialog::SignOut => ("Sign out?", "Sign out", "Playback will stop. Sign back in to access this account’s library.".to_owned(),true),
                    Dialog::ClearArt => ("Clear thumbnail cache?", "Clear", "Artwork will reload when you open it again.".into(),true),
                    Dialog::ClearOffline => ("Remove all offline media?", "Remove all", format!("Remove {} of saved music from this device and turn off offline mode? Your cloud library will stay intact.",format_size(app.offline.bytes())),true),
                    Dialog::UnlinkYoutube => ("Disconnect YouTube?", "Disconnect", "Your YouTube likes will stop syncing with this account.".into(),true),
                    Dialog::UnlinkDrive(_,name) => ("Disconnect Google Drive?", "Disconnect",format!("Videos from {name} will leave your library. Files will stay in Google Drive."),true),
                    Dialog::Pair(service) => ("Connect an account", "Check connection",format!("Open Flixisx on Android and sign in as {}. In Settings, connect {service} and approve Google’s permission request. Then check the connection here.",app.config.email.as_deref().unwrap_or("the same user")),false),
                    Dialog::Upload => ("Upload media", "", "Choose the library you want to manage.".into(),false),
                    Dialog::Folders(_) => ("Manage Drive folders", "Save changes",String::new(),false),
                    Dialog::Info => ("App info","Done",format!("{}   ·   {}\n{} · {} · {} build\n\nData is saved in {}",crate::APP_TITLE,env!("CARGO_PKG_VERSION"),std::env::consts::OS,std::env::consts::ARCH,if cfg!(debug_assertions){"development"}else{"release"},AppConfig::path().and_then(|p|p.parent().map(|p|p.display().to_string())).unwrap_or_default()),false),
                };
                ui.label(RichText::new(title).font(display_font(21.)));
                if !text.is_empty() {ui.label(text);}
                if let Dialog::Folders(picker) = &mut dialog {picker.show(ui,app);}
                if let Dialog::Upload = &dialog {
                    for (mode, label) in [(AppMode::Music,"Music"),(AppMode::Movies,"Movies")] {
                        if ui.add_sized([ui.available_width(),38.], Button::new(label)).clicked() {
                            app.mode = mode;
                            app.config.last_mode = label.to_lowercase();
                            app.save_config();
                            app.navigate(NavTab::Manage);
                            cancel = true;
                        }
                    }
                }
                ui.horizontal(|ui| {
                    if !matches!(dialog, Dialog::Info) && ui.button("Cancel").clicked() {cancel = true;}
                    ui.with_layout(Layout::right_to_left(Align::Center), |ui| {
                        if !label.is_empty() {
                            accept = ui.add(Button::new(RichText::new(label).font(semibold(13.)).color(BG_CHROME)).fill(if danger {DANGER} else {ACCENT})).clicked();
                        }
                    });
                });
            });
        if cancel || modal.should_close() {
            return;
        }
        if !accept {
            self.dialog = Some(dialog);
            return;
        }
        let api = app.api.clone();
        match dialog {
            Dialog::SignOut => app.sign_out(),
            Dialog::ClearArt => {
                app.covers = CoverCache::new();
                app.notice = Some(("Thumbnail cache cleared".into(), Instant::now()));
            }
            Dialog::ClearOffline => {
                if let Err(error) = app.offline.clear() {
                    app.status_toast = Some(error.to_string());
                } else {
                    self.disk = Load::Idle;
                    if app.cached_library {
                        app.cached_library = false;
                        app.tracks.clear();
                        app.copies = Default::default();
                    }
                    app.notice = Some(("Offline cache cleared".into(), Instant::now()));
                }
            }
            Dialog::UnlinkYoutube => self.write(
                app,
                async move { api.disconnect_youtube().await },
                "YouTube disconnected",
            ),
            Dialog::UnlinkDrive(id, _) => self.write(
                app,
                async move { api.disconnect_drive(&id).await },
                "Drive disconnected",
            ),
            Dialog::Folders(picker) => self.write(
                app,
                async move { api.set_drive_roots(&picker.drive, &picker.selected).await },
                "Video locations updated",
            ),
            Dialog::Pair(_) => {
                self.refresh();
                app.refresh_library();
            }
            Dialog::Upload | Dialog::Info => {}
        }
    }
}

pub(super) struct Release {
    tag: String,
    url: String,
}

fn version(tag: &str) -> Option<[u32; 3]> {
    let mut fields = tag
        .trim_start_matches("desktop-")
        .trim_start_matches('v')
        .split('.');
    let result = [
        fields.next()?.parse().ok()?,
        fields.next()?.parse().ok()?,
        fields.next()?.parse().ok()?,
    ];
    fields.next().is_none().then_some(result)
}

async fn check_release() -> Result<Option<Release>> {
    let releases: Vec<serde_json::Value> = reqwest::Client::new()
        .get("https://api.github.com/repos/Achinta005/Flixisx/releases")
        .header("User-Agent", crate::APP_ID)
        .timeout(Duration::from_secs(15))
        .send()
        .await?
        .error_for_status()?
        .json()
        .await?;
    let current = version(env!("CARGO_PKG_VERSION")).unwrap_or_default();
    let mut latest = None;
    let mut best = current;
    for r in releases {
        if r["draft"] == true || r["prerelease"] == true {
            continue;
        }
        let Some(tag) = r["tag_name"].as_str() else {
            continue;
        };
        let Some(number) = version(tag).filter(|v| *v > best) else {
            continue;
        };
        for asset in r["assets"].as_array().into_iter().flatten() {
            let name = asset["name"].as_str().unwrap_or("").to_lowercase();
            let supported = match std::env::consts::OS {
                "linux" => name.ends_with(".deb") || name.ends_with(".appimage"),
                "windows" => name.ends_with(".msi") || name.ends_with(".exe"),
                "macos" => name.ends_with(".dmg"),
                _ => false,
            };
            let url = asset["browser_download_url"].as_str().unwrap_or("");
            if supported
                && url.starts_with("https://github.com/Achinta005/Flixisx/releases/download/")
            {
                best = number;
                latest = Some(Release {
                    tag: tag.into(),
                    url: url.into(),
                });
                break;
            }
        }
    }
    Ok(latest)
}

pub(super) async fn disk_space() -> Result<(u64, u64)> {
    let dirs = directories::ProjectDirs::from("me", "achinta", crate::APP_ID)
        .context("No data directory")?;
    let path = dirs
        .data_local_dir()
        .ancestors()
        .find(|p| p.is_dir())
        .context("Device storage unavailable")?;
    let output = tokio::process::Command::new("df")
        .arg("-Pk")
        .arg(path)
        .output()
        .await?;
    let data = String::from_utf8_lossy(&output.stdout);
    let row = data.lines().nth(1).context("Device storage unavailable")?;
    let mut fields = row.split_whitespace();
    let total: u64 = fields.nth(1).context("Missing total space")?.parse()?;
    let free: u64 = fields.nth(1).context("Missing free space")?.parse()?;
    Ok((total * 1024, free * 1024))
}

async fn download_and_install_release(url: &str) -> Result<&'static str> {
    if !url.starts_with("https://github.com/Achinta005/Flixisx/releases/download/") {
        anyhow::bail!("Untrusted release URL");
    }
    let filename = url
        .rsplit('/')
        .next()
        .filter(|s| !s.is_empty())
        .context("Missing release filename")?;
    let dest = std::env::temp_dir().join(format!("flixisx-update-{filename}"));
    let bytes = reqwest::Client::new()
        .get(url)
        .header("User-Agent", crate::APP_ID)
        .timeout(Duration::from_secs(300))
        .send()
        .await?
        .error_for_status()?
        .bytes()
        .await?;
    tokio::fs::write(&dest, &bytes).await?;

    #[cfg(target_os = "linux")]
    {
        if filename.ends_with(".deb") {
            let status = tokio::process::Command::new("pkexec")
                .args(["apt", "install", "-y"])
                .arg(&dest)
                .status()
                .await
                .context("Could not launch pkexec installer")?;
            if status.success() {
                if let Ok(current) = std::env::current_exe() {
                    let _ = std::process::Command::new(current).spawn();
                }
                std::process::exit(0);
            }
            anyhow::bail!("Installer exited with {status}");
        }
        anyhow::bail!("Unsupported Linux update package: {filename}");
    }

    #[cfg(target_os = "windows")]
    {
        let current = std::env::current_exe().context("Could not locate current executable")?;
        if filename.to_lowercase().contains("setup") && filename.ends_with(".exe") {
            let script = format!(
                "ping 127.0.0.1 -n 2 > nul && \"{}\" /S && start \"\" \"{}\"",
                dest.display(),
                current.display()
            );
            tokio::process::Command::new("cmd")
                .args(["/C", &script])
                .spawn()
                .context("Could not start installer helper")?;
            std::process::exit(0);
        } else if filename.ends_with(".exe") {
            let script = format!(
                "ping 127.0.0.1 -n 3 > nul && copy /Y \"{}\" \"{}\" && start \"\" \"{}\"",
                dest.display(),
                current.display(),
                current.display()
            );
            tokio::process::Command::new("cmd")
                .args(["/C", &script])
                .spawn()
                .context("Could not start update helper")?;
            std::process::exit(0);
        }
        anyhow::bail!("Unsupported Windows update package: {filename}");
    }

    #[cfg(not(any(target_os = "linux", target_os = "windows")))]
    {
        anyhow::bail!("Automatic install is not supported on this OS");
    }
}
