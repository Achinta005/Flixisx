use super::*;

#[derive(Clone, Copy, PartialEq, Eq, Hash)]
pub(super) enum Page {
    Main,
    Speed,
    Audio,
    Subtitles,
    Tracks,
    Videos,
}

impl Page {
    fn title(self) -> &'static str {
        match self {
            Self::Main => "Player",
            Self::Speed => "Playback",
            Self::Audio => "Audio track",
            Self::Subtitles => "Subtitles",
            Self::Tracks => "Audio & subtitles",
            Self::Videos => "Videos in this list",
        }
    }
}

#[derive(Clone, Copy)]
pub(super) struct Menu {
    pub page: Page,
    origin: Option<Pos2>,
    opened: u64,
}

impl Menu {
    pub fn at(ctx: &egui::Context, pos: Pos2) -> Self {
        Self {
            page: Page::Main,
            origin: Some(pos),
            opened: ctx.cumulative_pass_nr(),
        }
    }

    pub fn control(ctx: &egui::Context, page: Page) -> Self {
        Self {
            page,
            origin: None,
            opened: ctx.cumulative_pass_nr(),
        }
    }
}

const WIDTH: f32 = 304.;
const ROW: f32 = 37.;

struct Choice {
    label: String,
    key: String,
    icon: Option<Icon>,
    selected: bool,
    action: Action,
}

impl Choice {
    fn item(icon: Icon, label: &str, key: &str, action: Action) -> Self {
        Self {
            label: label.into(),
            key: key.into(),
            icon: Some(icon),
            selected: false,
            action,
        }
    }

    fn option(label: impl Into<String>, selected: bool, action: Action) -> Self {
        Self {
            label: label.into(),
            key: String::new(),
            icon: None,
            selected,
            action,
        }
    }

    fn show(&self, ui: &mut Ui, assets: &BundledAssets) -> bool {
        let rect = row(ui, ROW);
        let response = hit(ui, rect, &self.label);
        let p = ui.painter();
        if response.hovered() || self.selected {
            p.rect_filled(
                rect.shrink2(vec2(0., 1.)),
                8,
                if response.hovered() {
                    white(24)
                } else {
                    ACCENT.gamma_multiply(0.13)
                },
            );
        }
        let color = if self.selected {
            ACCENT_SOFT
        } else {
            INK_PRIMARY
        };
        let left = rect.left_center();
        if let Some(icon) = self.icon.or(self.selected.then_some(Icon::Check)) {
            assets.icon(p, icon, left + vec2(20., 0.), 17., color);
        }
        let end = rect.right_center();
        let branch = matches!(self.action, Action::Open(_));
        if branch {
            assets.icon(p, Icon::Right, end - vec2(16., 0.), 15., INK_MUTED);
        }
        let badge = p.text(
            end - vec2(if branch { 34. } else { 13. }, 0.),
            Align2::RIGHT_CENTER,
            &self.key,
            semibold(12.),
            INK_MUTED,
        );
        let width = badge.left() - left.x - 52.;
        clipped(
            p,
            left + vec2(40., 0.),
            width,
            &self.label,
            semibold(13.5),
            color,
        );
        if response.hovered()
            && p.layout_no_wrap(self.label.clone(), semibold(13.5), color)
                .size()
                .x
                > width
        {
            response.clone().on_hover_text(&self.label);
        }
        response.clicked()
    }
}

impl FlixisxApp {
    fn movie_choices(
        &self,
        page: Page,
        snap: &PlayerSnapshot,
    ) -> (Vec<Choice>, Vec<(usize, &'static str)>) {
        use Choice as C;
        let mut entries = Vec::new();
        let mut labels = Vec::new();
        match page {
            Page::Main => {
                let play = if snap.paused {
                    (Icon::Play, "Play")
                } else {
                    (Icon::Pause, "Pause")
                };
                let full = if self.movie.full {
                    (Icon::Collapse, "Exit fullscreen")
                } else {
                    (Icon::Expand, "Fullscreen")
                };
                entries.push(C::item(play.0, play.1, "Space", Action::Play));
                entries.push(C::item(full.0, full.1, "F", Action::Fullscreen));
                labels.push((entries.len(), ""));
                entries.push(C::item(
                    Icon::Speed,
                    "Playback",
                    &format!("{}×", RATES[self.movie.rate]),
                    Action::Open(Page::Speed),
                ));
                entries.push(C::item(
                    Icon::Headphones,
                    "Audio track",
                    "B",
                    Action::Open(Page::Audio),
                ));
                entries.push(C::item(
                    Icon::Captions,
                    "Subtitles",
                    "V",
                    Action::Open(Page::Subtitles),
                ));
                if self.movie.videos.len() > 1 {
                    entries.push(C::item(
                        Icon::Queue,
                        "Video queue",
                        "",
                        Action::Open(Page::Videos),
                    ));
                }
                labels.push((entries.len(), ""));
                if self.sharing.available
                    && self.current_track.as_ref().is_some_and(|t| !t.shared())
                {
                    entries.push(C::item(Icon::Artist, "Share video", "", Action::Share));
                }
                entries.push(C::item(Icon::Back, "Back to library", "", Action::Back));
            }
            Page::Speed => {
                let step = self.config.skip_seconds as i32;
                entries.push(C::item(
                    Icon::Rewind,
                    &format!("Back {step} seconds"),
                    "←",
                    Action::Skip(-step),
                ));
                entries.push(C::item(
                    Icon::Forward,
                    &format!("Forward {step} seconds"),
                    "→",
                    Action::Skip(step),
                ));
                labels.push((entries.len(), "SPEED"));
                for (i, rate) in RATES.iter().enumerate() {
                    entries.push(C::option(
                        if i == NORMAL {
                            "Normal   ·   1×".into()
                        } else {
                            format!("{rate}×")
                        },
                        self.movie.rate == i,
                        Action::Speed(i),
                    ));
                }
            }
            Page::Audio | Page::Subtitles | Page::Tracks => {
                if page != Page::Subtitles {
                    let muted = self.config.volume == 0.;
                    entries.push(C::item(
                        if muted { Icon::Muted } else { Icon::Volume },
                        if muted { "Unmute" } else { "Mute" },
                        "M",
                        Action::Mute,
                    ));
                    labels.push((
                        entries.len(),
                        if snap.audio_tracks.is_empty() {
                            "NO AUDIO TRACKS"
                        } else {
                            "AUDIO"
                        },
                    ));
                    for track in &snap.audio_tracks {
                        entries.push(C::option(
                            &track.label,
                            track.selected,
                            Action::Audio(track.id),
                        ));
                    }
                }
                if page != Page::Audio {
                    if page == Page::Tracks {
                        labels.push((entries.len(), "SUBTITLES"));
                    }
                    entries.push(C::option(
                        "Off",
                        !snap.sub_tracks.iter().any(|t| t.selected),
                        Action::Subtitle(None),
                    ));
                    for track in &snap.sub_tracks {
                        entries.push(C::option(
                            &track.label,
                            track.selected,
                            Action::Subtitle(Some(track.id)),
                        ));
                    }
                    labels.push((entries.len(), ""));
                    entries.push(C::item(
                        Icon::Folder,
                        "Load subtitle file…",
                        "",
                        Action::LoadSubtitle,
                    ));
                }
            }
            Page::Videos => {
                for (i, track) in self.movie.videos.iter().enumerate() {
                    entries.push(C::option(
                        title(track),
                        self.movie.index == i,
                        Action::Movie(i),
                    ));
                }
            }
        }
        (entries, labels)
    }

    pub(super) fn movie_menu(&mut self, ctx: &egui::Context, menu: Menu, snap: &PlayerSnapshot) {
        let (entries, labels) = self.movie_choices(menu.page, snap);
        let panel_header = if menu.page == Page::Main { 0. } else { 44. };
        let label_height = |label: &str| if label.is_empty() { 11. } else { 29. };
        let content =
            ROW * entries.len() as f32 + labels.iter().map(|(_, s)| label_height(s)).sum::<f32>();
        let bounds = ctx.screen_rect().shrink(12.);
        let height = (content + panel_header + 16.).min(bounds.height() - 106.);
        let start = menu
            .origin
            .unwrap_or_else(|| bounds.right_bottom() - vec2(WIDTH + 14., height + 99.));
        let origin = pos2(
            start.x.clamp(bounds.left(), bounds.right() - WIDTH),
            start.y.clamp(bounds.top(), bounds.bottom() - height),
        );
        let mut action = None;
        let mut close = false;
        let popup = egui::Area::new(egui::Id::new(("movie-menu", menu.page)))
            .order(egui::Order::Foreground)
            .fixed_pos(origin)
            .movable(false)
            .fade_in(false)
            .show(ctx, |ui| {
                let size = vec2(WIDTH, height);
                ui.set_min_size(size);
                ui.set_max_size(size);
                let r = ui.max_rect();
                let panel = Color32::from_rgba_unmultiplied(22, 22, 25, 249);
                ui.painter().add(
                    egui::epaint::Shadow {
                        offset: [0, 6],
                        blur: 28,
                        spread: 1,
                        color: Color32::from_black_alpha(116),
                    }
                    .as_shape(r, 14),
                );
                ui.painter().rect(
                    r,
                    14,
                    panel,
                    Stroke::new(1_f32, white(35)),
                    StrokeKind::Inside,
                );
                if panel_header > 0. {
                    let center = r.left_top() + vec2(24., 26.);
                    let back = menu.origin.is_some();
                    if back
                        && self
                            .icon_button(ui, center, Icon::Back, "Back to player menu", INK_PRIMARY)
                            .clicked()
                    {
                        action = Some(Action::Open(Page::Main));
                    }
                    text(
                        ui.painter(),
                        center + vec2(if back { 24. } else { -5. }, 0.),
                        menu.page.title(),
                        semibold(15.),
                        INK_PRIMARY,
                    );
                    close = self
                        .icon_button(
                            ui,
                            pos2(r.right() - 25., center.y),
                            Icon::Close,
                            "Close  ·  Esc",
                            INK_SOFT,
                        )
                        .clicked();
                }
                let mut rect = r.shrink(8.);
                rect.min.y += panel_header;
                let mut body = ui.new_child(UiBuilder::new().max_rect(rect));
                body.spacing_mut().item_spacing = Vec2::ZERO;
                vertical_scroll()
                    .id_salt(("movie-options", menu.page))
                    .auto_shrink([false, false])
                    .show(&mut body, |ui| {
                        for i in 0..=entries.len() {
                            for &(_, label) in labels.iter().filter(|(idx, _)| *idx == i) {
                                let h = row(ui, label_height(label)).shrink2(vec2(12., 0.));
                                if label.is_empty() {
                                    ui.painter().line_segment(
                                        [h.left_center(), h.right_center()],
                                        Stroke::new(1_f32, white(25)),
                                    );
                                } else {
                                    caps(ui.painter(), h.left_center(), label, INK_MUTED);
                                }
                            }
                            if let Some(item) = entries.get(i) {
                                if item.show(ui, &self.assets) {
                                    action = Some(item.action);
                                }
                            }
                        }
                    });
            });
        if close || (menu.opened != ctx.cumulative_pass_nr() && popup.response.clicked_elsewhere())
        {
            self.movie.menu = None;
        } else if let Some(action) = action {
            self.movie_action(ctx, action);
        }
    }
}
