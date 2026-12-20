//! Store account and library views, sharing the original Steam and GOG login frame.
use crate::atlas::TextureAtlas;
use crate::renderer::{DrawList, Rect};
use crate::state::{icon_id, GogState, Rgba, Skin, SteamState, UiState};
use crate::ui_home::UiController;
use crate::ui_widgets::{center_square, measure_text_multiline, measure_text_w};

const BLUE: Rgba = Rgba::from_rgb_hex(0x66c0f4, 1.);
const PANEL: Rgba = Rgba::from_rgb_hex(0x192634, 1.);
const TEXT: Rgba = Rgba::from_rgb_hex(0xd6dce4, 1.);
const MUTED: Rgba = Rgba::from_rgb_hex(0xa0afbf, 1.);
const ERROR: Rgba = Rgba::from_rgb_hex(0xffb5ac, 1.);
const BRAND: Rgba = Rgba::from_rgb_hex(0xe6edf5, 1.);
const AUTH: Rgba = Rgba::from_rgb_hex(0x181f29, 1.);

struct Canvas<'a> {
    ctrl: &'a mut UiController,
    atlas: &'a mut TextureAtlas,
    list: &'a mut DrawList,
    dp: f32,
}

#[derive(Clone, Copy)]
enum Button {
    Primary,
    Filled,
    Text,
}

impl Canvas<'_> {
    fn label(&mut self, r: Rect, text: &str, sp: f32, bold: bool, align: u8, color: Rgba) {
        let px = sp * self.dp;
        let (_, h) = measure_text_w(self.atlas, text, px, bold, r.w);
        self.list.text(
            self.atlas,
            text,
            r.x,
            r.y + (r.h - h) * 0.5,
            px,
            bold,
            r.w,
            1,
            align,
            color,
        );
    }

    fn text_h(&mut self, text: &str, sp: f32, w: f32) -> f32 {
        measure_text_multiline(self.atlas, text, sp * self.dp, false, w, 40).1
    }

    fn paragraph(&mut self, r: Rect, text: &str, sp: f32, color: Rgba) {
        self.list.text(
            self.atlas,
            text,
            r.x,
            r.y,
            sp * self.dp,
            false,
            r.w,
            40,
            0,
            color,
        );
    }

    fn brand(&mut self, x: f32, y: f32) {
        let d = self.dp;
        self.list.icon(
            Rect::new(x, y, 30. * d, 30. * d),
            icon_id::STEAM_ICON,
            BRAND,
        );
        self.label(
            Rect::new(x + 40. * d, y, 97. * d, 30. * d),
            "S\u{200a}T\u{200a}E\u{200a}A\u{200a}M",
            18.,
            true,
            0,
            BRAND,
        );
    }

    fn button(&mut self, id: u32, r: Rect, text: &str, action: &str, enabled: bool, kind: Button) {
        let d = self.dp;
        let pressed = self.ctrl.push_hit(id, r, action, enabled);
        let color = match kind {
            Button::Primary => {
                self.list.gradient3(
                    r,
                    5. * d,
                    Rgba::from_rgb_hex(0x087bbd, 1.),
                    Rgba::from_rgb_hex(0x156cd4, 1.),
                    Rgba::from_rgb_hex(0x215dea, 1.),
                    if enabled { 1. - pressed * 0.16 } else { 0.5 },
                );
                Rgba::WHITE
            }
            Button::Filled => {
                self.list.rect_rounded(
                    r,
                    r.h * 0.5,
                    2.,
                    if enabled {
                        BLUE.with_alpha(1. - pressed * 0.2)
                    } else {
                        TEXT.with_alpha(0.12)
                    },
                );
                if enabled {
                    Rgba::from_rgb_hex(0x00344b, 1.)
                } else {
                    TEXT.with_alpha(0.38)
                }
            }
            Button::Text => {
                if pressed > 0. {
                    self.list
                        .rect_rounded(r, r.h * 0.5, 2., BLUE.with_alpha(0.12));
                }
                if enabled {
                    BLUE
                } else {
                    TEXT.with_alpha(0.38)
                }
            }
        };
        self.label(
            r.inset(6. * d, 0.),
            text,
            if matches!(kind, Button::Primary) {
                13.
            } else {
                14.
            },
            false,
            1,
            color,
        );
    }

    fn progress(&mut self, r: Rect) {
        let d = self.dp;
        self.list.rect_rounded(r, 2. * d, 2., BLUE.with_alpha(0.18));
        let t = (self.ctrl.ui_time * 0.7).fract();
        let x0 = (t * 1.45 - 0.45).max(0.);
        let x1 = (t * 1.45).min(1.);
        self.list.rect_rounded(
            Rect::new(r.x + r.w * x0, r.y, r.w * (x1 - x0), r.h),
            2. * d,
            2.,
            BLUE,
        );
    }

    fn field(
        &mut self,
        r: Rect,
        index: u8,
        label: &str,
        value: &str,
        focused: bool,
        enabled: bool,
    ) {
        let d = self.dp;
        let action = match index {
            1 => "prompt:steam.user",
            2 => "prompt:steam.password",
            _ => "prompt:steam.guard",
        };
        self.label(
            Rect::new(r.x, r.y, r.w, 15. * d),
            label,
            11.,
            false,
            0,
            if index == 2 { MUTED } else { BLUE },
        );
        let input = Rect::new(r.x, r.y + 20. * d, r.w, 42. * d);
        self.ctrl
            .push_hit(7210 + index as u32, input, action, enabled);
        self.list
            .rect_rounded(input, 4. * d, 2., Rgba::from_rgb_hex(0x303945, 1.));
        let inner = input.inset(13. * d, 0.);
        self.list.push_scissor(inner);
        // Draw from the caret backwards so long inputs scroll without rasterizing every suffix.
        // Guard codes use individual glyphs and never become a single cached text texture.
        let mut x = inner.x;
        if focused || index == 3 {
            let mut glyphs = Vec::new();
            let mut total = 0.;
            for ch in value.chars().rev() {
                let glyph = ch.to_string();
                let width = measure_text_w(self.atlas, &glyph, 16. * d, false, 24. * d).0;
                total += width;
                glyphs.push((glyph, width));
                if total >= inner.w {
                    break;
                }
            }
            x -= (total + 2. * d - inner.w).max(0.);
            for (glyph, width) in glyphs.into_iter().rev() {
                self.label(
                    Rect::new(x, inner.y, 24. * d, inner.h),
                    &glyph,
                    16.,
                    false,
                    0,
                    Rgba::WHITE,
                );
                x += width;
            }
        } else {
            self.label(inner, value, 16., false, 0, Rgba::WHITE);
        }
        if focused && (self.ctrl.ui_time * 2.).floor() as i32 % 2 == 0 {
            self.list.rect_rounded(
                Rect::new(
                    x.min(inner.right() - 2. * d),
                    inner.y + 10. * d,
                    1.5 * d,
                    22. * d,
                ),
                0.,
                2.,
                BLUE,
            );
        }
        self.list.pop_scissor();
    }
}

pub fn build(
    ctrl: &mut UiController,
    state: &UiState,
    s: &SteamState,
    body: Rect,
    dp: f32,
    atlas: &mut TextureAtlas,
    list: &mut DrawList,
) -> f32 {
    let mut c = Canvas {
        ctrl,
        atlas,
        list,
        dp,
    };
    let narrow = s.width_dp <= 560;
    c.list.push_scissor(body);
    let h = if s.phase == "ready" {
        library(&mut c, s, body, narrow, !state.busy && !s.pending)
    } else if s.phase == "loading" && s.error.is_empty() {
        let side = 22. * dp;
        let center = center_square(body, side * 2.);
        for i in 0..16 {
            let a = c.ctrl.ui_time * 5. + i as f32 * std::f32::consts::TAU / 20.;
            c.list.rect_rounded(
                Rect::new(
                    center.x + side + (side - 4. * dp) * a.cos(),
                    center.y + side + (side - 4. * dp) * a.sin(),
                    4. * dp,
                    4. * dp,
                ),
                2. * dp,
                2.,
                BLUE.with_alpha(0.2 + i as f32 * 0.05),
            );
        }
        body.h
    } else {
        login(&mut c, state, s, body, narrow)
    };
    c.list.pop_scissor();
    h
}

enum Row<'a> {
    Header,
    Text(&'a str, Rgba),
    Field(u8, &'a str, &'a str),
    Action(&'a str, &'static str, bool, Button),
    Progress,
    Privacy,
}

struct LoginFrame {
    narrow: bool,
    form_w: f32,
    intro_w: f32,
    intro_h: f32,
    desc_h: f32,
    intro_text: String,
}

impl LoginFrame {
    fn measure(c: &mut Canvas, body: Rect, width_dp: i32, l: &[String]) -> Self {
        let d = c.dp;
        let narrow = width_dp <= 560;
        let form_w = if narrow {
            body.w
        } else {
            (width_dp as f32 * 0.55 * d).min(620. * d).min(body.w * 0.7)
        };
        let intro_w = if narrow { body.w } else { body.w - form_w };
        let text_w = (intro_w - 40. * d).max(1.);
        let intro_text = format!("{}{}{}", l[2], if narrow { "" } else { "\n" }, l[3]);
        let desc_h = c
            .text_h(&intro_text, 13., text_w)
            .max(if narrow { 21. } else { 42. } * d);
        let intro_h = if narrow {
            (40. + 30. + 15. + 35. + 15.) * d + desc_h
        } else {
            body.h
        };

        Self {
            narrow,
            form_w,
            intro_w,
            intro_h,
            desc_h,
            intro_text,
        }
    }

    fn paint(&self, c: &mut Canvas, body: Rect, l: &[String], offset: f32, gog: bool) {
        let d = c.dp;
        let Self {
            narrow,
            intro_w,
            intro_h,
            desc_h,
            ref intro_text,
            ..
        } = *self;
        let intro = Rect::new(
            body.x,
            body.y - if narrow { offset } else { 0. },
            intro_w,
            intro_h,
        );
        c.list.split_gradient(
            body,
            intro,
            16. * d,
            Rgba::from_rgb_hex(if gog { 0x452d54 } else { 0x21384e }, 1.),
            PANEL,
            AUTH,
        );
        let inner = intro.inset(20. * d, 20. * d);
        c.list.push_scissor(intro);
        if gog {
            c.list.icon(
                Rect::new(inner.x, inner.y, 30. * d, 30. * d),
                icon_id::GOG_BRAND,
                TEXT,
            );
            c.label(
                Rect::new(inner.x + 40. * d, inner.y, 75. * d, 30. * d),
                "G\u{200a}O\u{200a}G",
                18.,
                true,
                0,
                TEXT,
            );
        } else {
            c.brand(inner.x, inner.y);
        }
        let gap = if narrow { 5. } else { 6. } * d;
        let title_h = 15. * d + 35. * d + desc_h + 2. * gap;
        let y = if narrow {
            inner.y + 30. * d + gap
        } else {
            (inner.y + (inner.h - title_h - 6. * d) * 0.5).max(inner.y + 34. * d)
        };
        c.label(
            Rect::new(inner.x, y, inner.w, 15. * d),
            &l[0],
            10.,
            false,
            0,
            BLUE,
        );
        c.label(
            Rect::new(inner.x, y + 15. * d + gap, inner.w, 35. * d),
            &l[1],
            26.,
            true,
            0,
            TEXT,
        );
        c.paragraph(
            Rect::new(inner.x, y + 50. * d + 2. * gap, inner.w, desc_h),
            intro_text,
            13.,
            MUTED,
        );
        if !narrow && inner.bottom() - 36. * d >= y + title_h {
            let icon = Rect::new(inner.x, inner.bottom() - 36. * d, 36. * d, 36. * d);
            c.list.rect_bordered(
                icon,
                8. * d,
                2.,
                Rgba::TRANSPARENT,
                Rgba::WHITE.with_alpha(0.12),
                d,
            );
            c.list.icon(
                icon.inset(5. * d, 5. * d),
                icon_id::TERRARIA_LOGO,
                Rgba::WHITE,
            );
            let x = icon.right() + 10. * d;
            c.label(
                Rect::new(x, icon.y, inner.right() - x, 19. * d),
                "Terraria",
                13.,
                false,
                0,
                TEXT,
            );
            c.label(
                Rect::new(x, icon.y + 19. * d, inner.right() - x, 16. * d),
                &l[4],
                10.,
                false,
                0,
                MUTED,
            );
        }
        c.list.pop_scissor();
    }
}

fn login(c: &mut Canvas, state: &UiState, s: &SteamState, body: Rect, narrow: bool) -> f32 {
    let d = c.dp;
    let l = &s.labels;
    let phase = s.phase.as_str();
    let guard = matches!(phase, "email" | "device");
    let waiting = matches!(
        phase,
        "connecting" | "reconnecting" | "authenticating" | "confirmation"
    );
    let enabled = !s.pending && !state.busy;
    let frame = LoginFrame::measure(c, body, s.width_dp, l);
    let (form_w, intro_h) = (frame.form_w, frame.intro_h);
    let w = (form_w - 48. * d).max(1.);
    let dots = "•".repeat(s.password_len as usize);
    let mut rows = vec![(Row::Header, 16. * d)];
    let add_text = |c: &mut Canvas, rows: &mut Vec<_>, text, color| {
        let h = c.text_h(text, 14., w);
        rows.push((Row::Text(text, color), h));
    };
    if !s.error.is_empty() {
        add_text(c, &mut rows, &s.error, ERROR);
    }
    if !s.message.is_empty() {
        add_text(
            c,
            &mut rows,
            &s.message,
            if phase == "error" { ERROR } else { MUTED },
        );
    }
    if guard {
        add_text(c, &mut rows, &l[15], TEXT);
        rows.push((Row::Field(3, &l[16], &s.guard), 62. * d));
        rows.push((
            Row::Action(
                &l[17],
                "steam.guard",
                !s.pending && !s.guard.trim().is_empty(),
                Button::Filled,
            ),
            44. * d,
        ));
    } else if waiting || phase == "loading" {
        rows.push((Row::Progress, 4. * d));
        if phase == "confirmation" {
            add_text(c, &mut rows, &l[14], TEXT);
        }
    } else if s.can_reconnect {
        add_text(c, &mut rows, &s.account, TEXT);
        rows.push((
            Row::Action(&l[13], "steam.reconnect", enabled, Button::Filled),
            44. * d,
        ));
    } else {
        rows.push((Row::Field(1, &l[7], &s.username), 62. * d));
        rows.push((Row::Field(2, &l[8], &dots), 62. * d));
        rows.push((
            Row::Action(
                &l[1],
                "steam.login",
                enabled && !s.username.trim().is_empty() && s.password_len > 0,
                Button::Primary,
            ),
            44. * d,
        ));
    }
    rows.push((Row::Privacy, c.text_h(&l[9], 10., w - 17. * d).max(15. * d)));
    if guard || waiting || s.can_reconnect {
        rows.push((
            Row::Action(
                &l[if guard || waiting { 11 } else { 12 }],
                "steam.logout",
                enabled,
                Button::Text,
            ),
            44. * d,
        ));
    } else if phase != "loading" {
        rows.push((
            Row::Action(&l[10], "steam.probe", enabled, Button::Text),
            44. * d,
        ));
    }
    if s.diagnostics {
        rows.push((
            Row::Action(&l[18], "steam.toggleDiag", true, Button::Text),
            44. * d,
        ));
        if !s.report.is_empty() {
            add_text(c, &mut rows, &s.report, TEXT);
        }
    }
    let auth_h =
        32. * d + rows.iter().map(|(_, h)| *h).sum::<f32>() + (rows.len() - 1) as f32 * 10. * d;
    let top = if narrow {
        intro_h
    } else {
        ((body.h - auth_h) * 0.5).max(0.)
    };
    let focus = match state.active_search_key.as_str() {
        "steam.user" => 1,
        "steam.password" => 2,
        "steam.guard" => 3,
        _ => 0,
    };
    let visible_h = if focus != 0 && s.ime_bottom > 0 {
        (s.ime_bottom as f32 - body.y).clamp(1., body.h)
    } else {
        body.h
    };
    let content = top + auth_h;
    let max_scroll = (content - visible_h).max(0.);
    if focus != 0 && c.ctrl.steam_focus != Some((focus, s.ime_bottom)) {
        let mut pos = top + 16. * d;
        for (row, h) in &rows {
            if matches!(row,Row::Field(i,_,_) if *i==focus) {
                let margin = (visible_h - *h).clamp(0., 16. * d);
                c.ctrl.scroll_y = c
                    .ctrl
                    .scroll_y
                    .min((pos - margin).max(0.))
                    .max(pos + *h + margin - visible_h);
                c.ctrl.scroll_vel = 0.;
                break;
            }
            pos += *h + 10. * d;
        }
    }
    c.ctrl.steam_focus = if focus == 0 {
        None
    } else {
        Some((focus, s.ime_bottom))
    };
    c.ctrl.scroll_y = c.ctrl.scroll_y.clamp(0., max_scroll);
    let offset = c.ctrl.scroll_y;
    frame.paint(c, body, l, offset, false);
    let form = Rect::new(
        body.right() - form_w,
        body.y
            + if narrow {
                (intro_h - offset).max(0.)
            } else {
                0.
            },
        form_w,
        (visible_h
            - if narrow {
                (intro_h - offset).max(0.)
            } else {
                0.
            })
        .max(0.),
    );
    c.ctrl.scroll_viewport = if narrow { body } else { form };
    c.ctrl.hit_clip = Some(form);
    c.list.push_scissor(form);
    let x = form.x + 24. * d;
    let mut y = body.y + top + 16. * d - offset;
    for (n, (row, h)) in rows.into_iter().enumerate() {
        let r = Rect::new(x, y, w, h);
        match row {
            Row::Header => {
                let safe = measure_text_w(c.atlas, &l[6], 10. * d, false, w * 0.5).0;
                c.label(
                    Rect::new(x, y, w - safe - 22. * d, h),
                    if guard || phase == "confirmation" {
                        "STEAM GUARD"
                    } else {
                        &l[5]
                    },
                    10.,
                    false,
                    0,
                    BLUE,
                );
                c.list.icon(
                    Rect::new(r.right() - safe - 17. * d, y + 2. * d, 12. * d, 12. * d),
                    icon_id::STEAM_LOCK,
                    TEXT,
                );
                c.label(
                    Rect::new(r.right() - safe, y, safe, h),
                    &l[6],
                    10.,
                    false,
                    2,
                    TEXT,
                );
            }
            Row::Text(text, color) => c.paragraph(r, text, 14., color),
            Row::Field(i, label, value) => c.field(r, i, label, value, i == focus, !s.pending),
            Row::Action(label, action, ok, kind) => {
                let mut button = r;
                if !matches!(kind, Button::Primary) {
                    button.w = (measure_text_w(c.atlas, label, 14. * d, false, w).0
                        + if matches!(kind, Button::Text) {
                            24.
                        } else {
                            48.
                        } * d)
                        .min(w);
                }
                c.button(7250 + n as u32, button, label, action, ok, kind);
            }
            Row::Progress => c.progress(r),
            Row::Privacy => {
                c.list.icon(
                    Rect::new(x, y + (h - 12. * d) * 0.5, 12. * d, 12. * d),
                    icon_id::STEAM_LOCK,
                    TEXT,
                );
                c.paragraph(Rect::new(x + 17. * d, y, w - 17. * d, h), &l[9], 10., MUTED);
            }
        }
        y += h + 10. * d;
    }
    c.list.pop_scissor();
    body.h + max_scroll
}

fn library(c: &mut Canvas, s: &SteamState, body: Rect, narrow: bool, enabled: bool) -> f32 {
    let d = c.dp;
    let l = &s.labels;
    let available = body.inset(18. * d, 18. * d);
    let w = available.w;
    let x = available.x;
    let start = available.y - c.ctrl.scroll_y;
    let mut y = start;
    c.list.rect_rounded(body, 16. * d, 2., PANEL);
    c.brand(x, y + 6. * d);
    let cloud = Rect::new(x + 132. * d, y, 42. * d, 42. * d);
    c.ctrl.push_hit(7300, cloud, "steam.cloudImport", enabled);
    c.list.icon(
        center_square(cloud, 24. * d),
        icon_id::STEAM_CLOUD,
        BLUE.with_alpha(if enabled { 1. } else { 0.4 }),
    );
    let wrap = w < 345. * d;
    if wrap {
        y += 44. * d;
    }
    let logout_w =
        (measure_text_w(c.atlas, &l[1], 11. * d, false, w * 0.4).0 + 24. * d).max(64. * d);
    let logout = Rect::new(available.right() - logout_w, y, logout_w, 42. * d);
    c.ctrl.push_hit(7301, logout, "steam.logout", enabled);
    c.label(
        logout,
        &l[1],
        11.,
        false,
        1,
        if enabled { BLUE } else { MUTED },
    );
    let account_x = if wrap {
        x
    } else {
        (logout.x - 172. * d).max(cloud.right() + 8. * d)
    };
    c.list.icon(
        Rect::new(account_x, y + 12. * d, 18. * d, 18. * d),
        icon_id::USER,
        TEXT,
    );
    let name = Rect::new(
        account_x + 26. * d,
        y + 4. * d,
        (logout.x - account_x - 30. * d).max(1.),
        18. * d,
    );
    c.label(name, &s.account, 12., false, 0, TEXT);
    c.label(
        Rect::new(name.x, name.bottom(), name.w, 15. * d),
        &l[0],
        10.,
        false,
        0,
        Rgba::from_rgb_hex(0x91b670, 1.),
    );
    y += 50. * d;
    c.list
        .rect_rounded(Rect::new(x, y, w, d), 0., 2., Rgba::WHITE.with_alpha(0.09));
    y += 9. * d;
    if !s.error.is_empty() {
        let h = c.text_h(&s.error, 14., w);
        c.paragraph(Rect::new(x, y, w, h), &s.error, 14., ERROR);
        y += h + 8. * d;
    }
    let art_w = if narrow { w } else { w * 0.34 };
    let has_art = c.atlas.has_thumb(s.header);
    let art_h = if has_art {
        art_w * 215. / 460.
    } else {
        155. * d
    };
    let art = Rect::new(x, y, art_w, art_h);
    let info_w = (if narrow { w } else { w - art_w } - 32. * d).max(1.);
    let info_x = if narrow { x } else { art.right() } + 16. * d;
    let info_y = if narrow { art.bottom() } else { y };
    let description_h = c.text_h(&s.description, 14., info_w);
    let facts_h = c.text_h(&s.facts, 14., info_w);
    let note_h = c.text_h(&l[11], 12., info_w);
    let col_w = ((info_w - 24. * d) / 3.).max(1.);
    let values = ["Linux · public", l[8].as_str(), l[9].as_str()];
    let value_h = values
        .iter()
        .map(|v| c.text_h(v, 11., col_w))
        .fold(15. * d, f32::max);
    let info_h = (32. + 15. + 32. + 20. + 15. + 44. + 6. * 6.) * d
        + description_h
        + value_h
        + note_h
        + if facts_h > 0. { facts_h + 6. * d } else { 0. };
    let bottom = (info_y + info_h).max(art.bottom());
    c.list.rect_rounded(
        Rect::new(x, y, w, bottom - y),
        10. * d,
        2.,
        Rgba::from_rgb_hex(0x121d28, 1.),
    );
    if has_art {
        c.list.thumb(art, s.header, Rgba::WHITE, 10. * d, 2., true);
    } else {
        c.list
            .rect_rounded(art, 10. * d, 2., Rgba::from_rgb_hex(0x253d36, 1.));
        let logo = Rect::new(x + (art_w - 52. * d) * 0.5, y + 28. * d, 52. * d, 52. * d);
        c.list.icon(logo, icon_id::TERRARIA_LOGO, Rgba::WHITE);
        c.label(
            Rect::new(x, logo.bottom(), art_w, 29. * d),
            "Terraria",
            20.,
            false,
            1,
            TEXT,
        );
        c.label(
            Rect::new(x, logo.bottom() + 29. * d, art_w, 16. * d),
            &l[4],
            10.,
            false,
            1,
            TEXT,
        );
    }
    y = info_y + 16. * d;
    for (text, sp, h, color) in [
        (&l[2], 10., 15., BLUE),
        (&s.game, 24., 32., TEXT),
        (&l[3], 14., 20., TEXT),
    ] {
        c.label(
            Rect::new(info_x, y, info_w, h * d),
            text,
            sp,
            false,
            0,
            color,
        );
        y += (h + 6.) * d;
    }
    for (text, h) in [(&s.description, description_h), (&s.facts, facts_h)] {
        if h > 0. {
            c.paragraph(Rect::new(info_x, y, info_w, h), text, 14., TEXT);
            y += h + 6. * d;
        }
    }
    for (i, value) in values.iter().enumerate() {
        let x = info_x + (col_w + 12. * d) * i as f32;
        c.label(
            Rect::new(x, y, col_w, 15. * d),
            &l[5 + i],
            10.,
            false,
            0,
            MUTED,
        );
        c.paragraph(Rect::new(x, y + 15. * d, col_w, value_h), value, 11., TEXT);
    }
    y += value_h + 21. * d;
    c.button(
        7302,
        Rect::new(info_x, y, info_w, 44. * d),
        &l[10],
        if s.queued {
            "nav:downloads"
        } else {
            "steam.downloadTerraria"
        },
        s.owned || s.queued,
        Button::Primary,
    );
    y += 50. * d;
    c.paragraph(Rect::new(info_x, y, info_w, note_h), &l[11], 12., TEXT);
    y = bottom + 8. * d;
    if s.loading {
        c.progress(Rect::new(x, y, w, 4. * d));
        y += 12. * d;
    }
    for (text, color) in [(&s.details_error, ERROR), (&s.stale, TEXT)] {
        if !text.is_empty() {
            let h = c.text_h(text, 14., w);
            c.paragraph(Rect::new(x, y, w, h), text, 14., color);
            y += h + 8. * d;
        }
    }
    for (i, action) in ["steam.refreshDetails", "nav:downloads"].iter().enumerate() {
        let width = (measure_text_w(c.atlas, &l[12 + i], 14. * d, false, w).0 + 24. * d).min(w);
        c.button(
            7303 + i as u32,
            Rect::new(x, y, width, 44. * d),
            &l[12 + i],
            action,
            i != 0 || !s.loading,
            Button::Text,
        );
        y += 52. * d;
    }
    y - start + 28. * d
}

pub fn build_gog(
    ctrl: &mut UiController,
    state: &UiState,
    s: &GogState,
    body: Rect,
    dp: f32,
    atlas: &mut TextureAtlas,
    list: &mut DrawList,
) -> f32 {
    let mut c = Canvas {
        ctrl,
        atlas,
        list,
        dp,
    };
    c.list.push_scissor(body);
    let height = if s.ready {
        gog_library(&mut c, state, s, body)
    } else {
        let l = &s.labels;
        let frame = LoginFrame::measure(&mut c, body, s.width_dp, l);
        frame.paint(&mut c, body, l, 0., true);
        let x = body.right() - frame.form_w;
        let mut y = body.y + if frame.narrow { frame.intro_h } else { 0. };
        let w = frame.form_w;
        if !s.domain.is_empty() {
            c.label(Rect::new(x, y, w, 24. * dp), &s.domain, 14., false, 0, TEXT);
            y += 24. * dp;
        }
        // Only viewport coordinates are exchanged with the official WebView.
        let panel = [
            x.round() as i32,
            y.round() as i32,
            body.right().round() as i32,
            body.bottom().round() as i32,
        ];
        if c.ctrl.gog_panel != Some(panel) {
            c.ctrl.gog_panel = Some(panel);
            let [left, top, right, bottom] = panel;
            c.ctrl
                .actions
                .push_back(format!("gog.panel:{left}:{top}:{right}:{bottom}"));
        }
        if !s.error.is_empty() {
            let h = c.text_h(&s.error, 14., w);
            c.paragraph(Rect::new(x, y, w, h), &s.error, 14., ERROR);
            gog_button(
                &mut c,
                state,
                7610,
                Rect::new(x, y + h, w, 44. * dp),
                &l[5],
                "gog.authorize",
                !s.pending,
                true,
            );
        } else if s.loading || s.pending {
            c.progress(Rect::new(x, y, w, 4. * dp));
        }
        body.h
    };
    c.list.pop_scissor();
    height
}

fn gog_button(
    c: &mut Canvas,
    state: &UiState,
    id: u32,
    mut rect: Rect,
    text: &str,
    action: &str,
    enabled: bool,
    primary: bool,
) {
    let d = c.dp;
    let liquid = state.skin == Skin::Liquid;
    let width = measure_text_w(c.atlas, text, 14. * d, false, rect.w).0;
    rect.w = rect.w.min(
        (width
            + if primary {
                48.
            } else if liquid {
                28.
            } else {
                20.
            } * d)
            .max(58. * d),
    );
    let pressed = c.ctrl.push_hit(id, rect, action, enabled);
    let radius = if liquid { rect.h / 2. } else { 9. * d };
    let fill = if primary {
        if enabled {
            BLUE.with_alpha(1. - pressed * 0.2)
        } else {
            TEXT.with_alpha(0.12)
        }
    } else {
        BLUE.with_alpha(pressed * 0.15)
    };
    c.list.rect_bordered(
        rect,
        radius,
        2.,
        fill,
        if primary {
            Rgba::TRANSPARENT
        } else {
            MUTED.with_alpha(0.6)
        },
        d,
    );
    let color = if !enabled {
        TEXT.with_alpha(0.38)
    } else if primary {
        Rgba::from_rgb_hex(0x00344b, 1.)
    } else {
        BLUE
    };
    c.label(rect.inset(6. * d, 0.), text, 14., false, 1, color);
}

fn gog_library(c: &mut Canvas, state: &UiState, s: &GogState, body: Rect) -> f32 {
    let d = c.dp;
    let l = &s.labels;
    let inner = body.inset(18. * d, 18. * d);
    let (x, w) = (inner.x, inner.w);
    let start = inner.y - c.ctrl.scroll_y;
    let mut y = start;
    c.list.rect_rounded(body, 16. * d, 2., AUTH);
    c.label(Rect::new(x, y, w, 24. * d), &s.account, 16., true, 0, TEXT);
    y += 32. * d;
    for (text, color) in [(&s.message, TEXT), (&s.error, ERROR), (&l[0], TEXT)] {
        if text.is_empty() {
            continue;
        }
        let h = c.text_h(text, 16., w).max(22. * d);
        c.paragraph(Rect::new(x, y, w, h), text, 16., color);
        y += h + 8. * d;
    }
    if s.owned {
        if s.loading {
            c.progress(Rect::new(x, y, w, 4. * d));
            y += 12. * d;
        }
        let selection = s.installers.iter().find(|item| item.selected);
        if !s.installers.is_empty() {
            let anchor = Rect::new(x, y, w, 40. * d);
            let radius = if state.skin == Skin::Liquid {
                20. * d
            } else {
                7. * d
            };
            let pressed = c
                .ctrl
                .push_hit(7611, anchor, "dropdown.toggle:7611", !s.pending);
            c.list.rect_bordered(
                anchor,
                radius,
                2.,
                BLUE.with_alpha(pressed * 0.15),
                MUTED.with_alpha(0.6),
                d,
            );
            let title = format!("{}  ⌄", selection.map_or("", |v| v.label.as_str()));
            c.label(anchor.inset(9. * d, 0.), &title, 12., false, 1, BLUE);
            if c.ctrl.open_dropdown_id == Some(7611) {
                c.ctrl.active_dropdown = Some(crate::ui_home::OpenDropdown {
                    anchor,
                    items: s.installers.clone(),
                });
            }
            y += 48. * d;
        }
        gog_button(
            c,
            state,
            7612,
            Rect::new(x, y, w, 44. * d),
            &l[1],
            "gog.download",
            selection.is_some() && !s.pending && !s.loading,
            true,
        );
        y += 52. * d;
        gog_button(
            c,
            state,
            7613,
            Rect::new(x, y, w, 44. * d),
            &l[2],
            "gog.refreshInstallers",
            !s.loading && !s.pending,
            false,
        );
        y += 52. * d;
    }
    gog_button(
        c,
        state,
        7614,
        Rect::new(x, y, w, 44. * d),
        &l[3],
        "gog.logout",
        !s.pending && !state.busy,
        false,
    );
    y += 52. * d;
    let h = c.text_h(&l[4], 12., w);
    c.paragraph(Rect::new(x, y, w, h), &l[4], 12., TEXT);
    y + h - start + 36. * d
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::renderer::DrawOp;

    fn fixture(phase: &str, width_dp: i32) -> SteamState {
        SteamState {
            phase: phase.into(),
            width_dp,
            labels: (0..19).map(|i| format!("label{i}")).collect(),
            ..Default::default()
        }
    }

    fn render(
        ctrl: &mut UiController,
        s: &SteamState,
        active: &str,
        w: f32,
        h: f32,
    ) -> (DrawList, f32) {
        ctrl.hits.clear();
        let body = Rect::new(0., 0., w, h);
        ctrl.hit_clip = Some(body);
        let mut atlas = TextureAtlas::new();
        let mut list = DrawList::new();
        let st = UiState {
            active_search_key: active.into(),
            ..Default::default()
        };
        let total = build(ctrl, &st, s, body, 1., &mut atlas, &mut list);
        (list, total)
    }

    fn enabled(ctrl: &UiController, action: &str) -> bool {
        ctrl.hits.iter().any(|h| h.enabled && h.action == action)
    }

    fn gog_frame(ctrl: &mut UiController, s: &GogState) -> f32 {
        let body = Rect::new(10., 50., s.width_dp as f32 - 90., 500.);
        ctrl.hits.clear();
        ctrl.hit_clip = Some(body);
        build_gog(
            ctrl,
            &UiState::default(),
            s,
            body,
            1.,
            &mut TextureAtlas::new(),
            &mut DrawList::new(),
        )
    }

    #[test]
    fn gog_login_pins_webview_to_the_frame_and_updates_on_rotation() {
        let mut ctrl = UiController::new();
        let mut s = GogState {
            width_dp: 900,
            labels: vec!["label".into(); 6],
            ..Default::default()
        };
        gog_frame(&mut ctrl, &s);
        assert_eq!(
            ctrl.actions.pop_front().as_deref(),
            Some("gog.panel:325:50:820:550")
        );
        gog_frame(&mut ctrl, &s);
        assert!(ctrl.actions.is_empty());
        s.width_dp = 400;
        gog_frame(&mut ctrl, &s);
        let [x, y, right, bottom] = ctrl.gog_panel.unwrap();
        assert_eq!((x, right, bottom), (10, 320, 550));
        assert!(y > 180 && y < 300);
        s.domain = "other.example".into();
        gog_frame(&mut ctrl, &s);
        assert_eq!(ctrl.gog_panel.unwrap()[1], y + 24);
        s.error = "failed".into();
        gog_frame(&mut ctrl, &s);
        assert!(enabled(&ctrl, "gog.authorize"));
    }

    #[test]
    fn gog_requires_ownership_and_an_installer_to_download() {
        let mut ctrl = UiController::new();
        let mut s = GogState {
            width_dp: 900,
            ready: true,
            labels: vec!["label".into(); 5],
            ..Default::default()
        };
        gog_frame(&mut ctrl, &s);
        assert!(enabled(&ctrl, "gog.logout"));
        assert!(!enabled(&ctrl, "gog.download") && !enabled(&ctrl, "gog.refreshInstallers"));
        s.owned = true;
        gog_frame(&mut ctrl, &s);
        assert!(enabled(&ctrl, "gog.refreshInstallers") && !enabled(&ctrl, "gog.download"));
        s.installers.push(crate::state::SettingChip {
            label: "1.0".into(),
            action: "gog.selectInstaller:1".into(),
            selected: true,
            enabled: true,
            progress: -1,
        });
        ctrl.open_dropdown_id = Some(7611);
        gog_frame(&mut ctrl, &s);
        assert!(enabled(&ctrl, "gog.download"));
        assert_eq!(
            ctrl.active_dropdown.as_ref().unwrap().items[0].action,
            "gog.selectInstaller:1"
        );
        s.pending = true;
        gog_frame(&mut ctrl, &s);
        assert!(!enabled(&ctrl, "gog.logout") && !enabled(&ctrl, "gog.download"));
    }

    #[test]
    fn login_breakpoint_and_inline_actions() {
        for width in [360, 560, 561, 960, 1500] {
            let mut c = UiController::new();
            let mut s = fixture("signedOut", width);
            let body = width as f32 - 60.;
            let (list, _) = render(&mut c, &s, "", body, 760.);
            let intro = list
                .ops
                .iter()
                .find_map(|op| match op {
                    DrawOp::SplitGradient { intro, .. } => Some(*intro),
                    _ => None,
                })
                .unwrap();
            let user = c
                .hits
                .iter()
                .find(|h| h.action == "prompt:steam.user")
                .unwrap()
                .rect;
            let pass = c
                .hits
                .iter()
                .find(|h| h.action == "prompt:steam.password")
                .unwrap()
                .rect;
            assert_eq!(user.h, 42.);
            assert_eq!(pass.y - user.y, 72.);
            if width <= 560 {
                assert!(user.y > intro.bottom());
                assert_eq!(intro.w, body);
            } else {
                assert_eq!(user.x, intro.right() + 24.);
                assert!(
                    (user.w + 48. - (width as f32 * 0.55).min(620.).min(body * 0.7)).abs() < 0.01
                );
            }
            assert!(!enabled(&c, "steam.login"));
            s.username = "sample".into();
            s.password_len = 7;
            render(&mut c, &s, "", body, 760.);
            assert!(enabled(&c, "steam.login") && enabled(&c, "steam.probe"));
            s.pending = true;
            render(&mut c, &s, "", body, 760.);
            assert!(!enabled(&c, "steam.login"));
        }
    }

    #[test]
    fn keyboard_keeps_focused_field_visible_and_diagnostics_scroll() {
        for width in [360, 820] {
            let mut c = UiController::new();
            let mut s = fixture("idle", width);
            s.ime_bottom = 150;
            s.diagnostics = true;
            s.report = "connection report\n".repeat(18);
            let (_, total) = render(&mut c, &s, "steam.password", width as f32 - 60., 340.);
            let input = c
                .hits
                .iter()
                .find(|h| h.action == "prompt:steam.password")
                .unwrap()
                .rect;
            assert!(input.bottom() <= 150. && input.h == 42.);
            assert!(total > 340.);
            assert!(!enabled(&c, "steam.toggleDiag"));
        }
    }

    #[test]
    fn guard_confirmation_and_reconnect_are_distinct() {
        let mut c = UiController::new();
        for phase in [
            "email",
            "device",
            "confirmation",
            "reconnecting",
            "connecting",
            "authenticating",
        ] {
            let mut s = fixture(phase, 820);
            s.can_reconnect = true;
            render(&mut c, &s, "", 700., 600.);
            assert!(enabled(&c, "steam.logout"));
            assert!(!enabled(&c, "steam.login") && !enabled(&c, "steam.reconnect"));
            assert!(!enabled(&c, "steam.guard"));
            s.guard = "ABCDE".into();
            render(&mut c, &s, "", 700., 600.);
            assert_eq!(
                enabled(&c, "steam.guard"),
                matches!(phase, "email" | "device")
            );
        }
        let mut s = fixture("error", 820);
        s.can_reconnect = true;
        s.diagnostics = true;
        render(&mut c, &s, "", 700., 600.);
        assert!(enabled(&c, "steam.reconnect") && enabled(&c, "steam.toggleDiag"));
        assert!(!enabled(&c, "prompt:steam.password"));
    }

    #[test]
    fn library_keeps_cloud_and_download_actions() {
        let mut c = UiController::new();
        let mut s = fixture("ready", 820);
        render(&mut c, &s, "", 700., 700.);
        assert!(enabled(&c, "steam.cloudImport") && enabled(&c, "steam.logout"));
        assert!(!enabled(&c, "steam.downloadTerraria"));
        s.owned = true;
        render(&mut c, &s, "", 700., 700.);
        assert!(enabled(&c, "steam.downloadTerraria") && enabled(&c, "steam.refreshDetails"));
        s.queued = true;
        render(&mut c, &s, "", 700., 700.);
        assert!(!enabled(&c, "steam.downloadTerraria"));
        assert!(enabled(&c, "nav:downloads"));
    }
}
