//! GOG sign-in and library views.
use crate::atlas::TextureAtlas;
use crate::renderer::{DrawList, Rect};
use crate::state::{icon_id, GogState, Rgba, Skin, UiState};
use crate::ui_home::UiController;
use crate::ui_widgets::{measure_text_multiline, measure_text_w};

const BLUE: Rgba = Rgba::from_rgb_hex(0x66c0f4, 1.);
const PANEL: Rgba = Rgba::from_rgb_hex(0x192634, 1.);
const TEXT: Rgba = Rgba::from_rgb_hex(0xd6dce4, 1.);
const MUTED: Rgba = Rgba::from_rgb_hex(0xa0afbf, 1.);
const ERROR: Rgba = Rgba::from_rgb_hex(0xffb5ac, 1.);
const AUTH: Rgba = Rgba::from_rgb_hex(0x181f29, 1.);

struct Canvas<'a> {
    ctrl: &'a mut UiController,
    atlas: &'a mut TextureAtlas,
    list: &'a mut DrawList,
    dp: f32,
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

    fn paint(&self, c: &mut Canvas, body: Rect, l: &[String]) {
        let d = c.dp;
        let Self {
            narrow,
            intro_w,
            intro_h,
            desc_h,
            ref intro_text,
            ..
        } = *self;
        let intro = Rect::new(body.x, body.y, intro_w, intro_h);
        c.list.split_gradient(
            body,
            intro,
            16. * d,
            Rgba::from_rgb_hex(0x452d54, 1.),
            PANEL,
            AUTH,
        );
        let inner = intro.inset(20. * d, 20. * d);
        c.list.push_scissor(intro);
        {
            c.list.icon(
                Rect::new(inner.x, inner.y, 30. * d, 30. * d),
                icon_id::GOG_BRAND,
                TEXT,
            );
            c.label(
                Rect::new(inner.x + 40. * d, inner.y, 75. * d, 30. * d),
                "G O G",
                18.,
                true,
                0,
                TEXT,
            );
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
        frame.paint(&mut c, body, l);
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
}
