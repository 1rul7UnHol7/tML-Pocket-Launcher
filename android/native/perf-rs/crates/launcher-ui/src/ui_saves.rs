//! Launcher save cards and read-only inspection panels.
use crate::atlas::{TextureAtlas, MAP_BLOCK, MAP_TEXTURE};
use crate::renderer::{DrawList, Rect};
use crate::state::*;
use crate::ui_home::UiController;
use crate::ui_widgets::{center_square, measure_text_multiline, measure_text_w};

#[derive(Default)]
pub struct View {
    selected: usize,
    equipment: EquipmentLayout,
    map: Rect,
    zoom: f32,
    shift: (f32, f32),
    spawn: (f32, f32),
    focus: (f32, f32),
    drag: Option<(f32, f32)>,
    tap: Option<(std::time::Instant, f32, f32)>,
    pub regions: Vec<ScrollArea>,
    offsets: std::collections::HashMap<u32, (f32, f32)>,
    swipe: Option<(ScrollArea, f32, f32, bool)>,
    trial: bool,
    pinch: Option<(f32, f32)>,
}

#[derive(Clone, Copy)]
pub struct ScrollArea {
    id: u32,
    rect: Rect,
    max_x: f32,
    max_y: f32,
}

#[derive(Default)]
struct EquipmentLayout {
    key: Option<(f32, f32, usize)>,
    rows: Vec<(bool, String, f32, f32)>,
    total: f32,
}

impl EquipmentLayout {
    fn measure(
        &mut self,
        s: &SavesState,
        width: f32,
        dp: f32,
        selected: usize,
        atlas: &mut TextureAtlas,
    ) {
        let key = (width, dp, selected);
        if self.key == Some(key) {
            return;
        }
        // Only cache real glyph heights. Android uploads text asynchronously, so an
        // estimated first frame must be remeasured even when the panel did not change.
        let mut ready = true;
        let mut height = |text: &str, size: f32, bold: bool, lines: i32| {
            if text.is_empty() {
                return 0.;
            }
            let max_width = width.ceil().max(1.) as i32;
            if let Some(entry) = atlas.lookup_or_request(text, size, bold, max_width, lines, 0) {
                entry.height
            } else {
                ready = false;
                crate::ui_widgets::estimate_text_size(text, size, width, lines).1
            }
        };
        self.rows.clear();
        self.total = 0.;
        for (i, v) in s.contents.iter().enumerate() {
            let header = i == 0 || s.contents[i - 1].section != v.section;
            let mut location = v.location.clone();
            for (shown, label) in [(v.wing, 63), (v.hidden, 64)] {
                if shown {
                    location.push_str(" · ");
                    location.push_str(&s.labels[label]);
                }
            }
            let lh = height(&location, 11. * dp, false, 3).max(15. * dp);
            let nh = height(&v.name, 13. * dp, i == selected, 2).max(17. * dp);
            let rh = (lh + nh + 10. * dp).max(42. * dp);
            self.rows.push((header, location, lh, rh));
            self.total += rh + 4. * dp + if header { 26. * dp } else { 0. };
        }
        self.key = ready.then_some(key);
    }
}

impl View {
    pub fn invalidate_equipment(&mut self) {
        self.equipment.key = None;
    }

    pub fn reset_panel(&mut self) {
        // Card rows stay mounted when a dialog closes. Reset only the dialog's own scroll areas.
        let mut offsets = std::mem::take(&mut self.offsets);
        offsets.retain(|id, _| *id >= 100000);
        *self = Self {
            offsets,
            ..Default::default()
        };
    }

    fn scroll(&mut self, id: u32, rect: Rect, w: f32, h: f32) -> (f32, f32) {
        let area = ScrollArea {
            id,
            rect,
            max_x: (w - rect.w).max(0.),
            max_y: (h - rect.h).max(0.),
        };
        let pos = self.offsets.entry(id).or_default();
        pos.0 = pos.0.min(area.max_x);
        pos.1 = pos.1.min(area.max_y);
        if area.max_x > 0. || area.max_y > 0. {
            self.regions.push(area);
        }
        *pos
    }

    fn scale(&mut self, factor: f32, x: f32, y: f32) {
        let old = self.zoom.max(1.0);
        self.zoom = (old * factor).clamp(1.0, 128.0);
        let k = self.zoom / old;
        let dx = x - self.map.x - self.map.w * 0.5;
        let dy = y - self.map.y - self.map.h * 0.5;
        self.shift = (dx + (self.shift.0 - dx) * k, dy + (self.shift.1 - dy) * k);
    }

    pub fn command(&mut self, command: &str) {
        match command {
            "all" => {
                self.zoom = 1.0;
                self.shift = (0.0, 0.0);
            }
            "spawn" => {
                self.zoom = 16.0;
                self.shift = (self.spawn.0 * 16.0, self.spawn.1 * 16.0);
            }
            "+" | "-" => self.scale(
                if command == "+" { 2.0 } else { 0.5 },
                self.map.x + self.map.w * 0.5,
                self.map.y + self.map.h * 0.5,
            ),
            "trial" => self.trial = !self.trial,
            _ => {
                if let Ok(i) = command.parse() {
                    self.selected = i;
                    self.offsets.remove(&3);
                }
            }
        }
    }

    pub fn touch(&mut self, action: i32, x: f32, y: f32, dp: f32) -> bool {
        if self.map.w <= 0.0 {
            if action == 0 {
                self.swipe = self
                    .regions
                    .iter()
                    .rev()
                    .find(|a| a.rect.contains(x, y))
                    .map(|a| (*a, x, y, false));
            } else if let Some((a, px, py, dragging)) = self.swipe {
                if action == 1 || action == 3 {
                    self.swipe = None;
                    return dragging;
                }
                if action != 2 {
                    return false;
                }
                let (dx, dy) = (px - x, py - y);
                if !dragging {
                    if dx.hypot(dy) < 6. * dp {
                        return false;
                    }
                    if (dx.abs() > dy.abs() && a.max_x == 0.)
                        || (dy.abs() >= dx.abs() && a.max_y == 0.)
                    {
                        self.swipe = None;
                        return false;
                    }
                }
                let offset = self.offsets.entry(a.id).or_default();
                offset.0 = (offset.0 + dx).clamp(0., a.max_x);
                offset.1 = (offset.1 + dy).clamp(0., a.max_y);
                self.swipe = Some((a, x, y, true));
                return true;
            }
            return false;
        }
        if action <= 3 {
            self.pinch = None;
        }
        match action {
            0 if self.map.contains(x, y) => {
                self.drag = Some((x, y));
                let now = std::time::Instant::now();
                if self.tap.is_some_and(|(t, tx, ty)| {
                    now.duration_since(t).as_millis() < 330 && (x - tx).hypot(y - ty) < 24.0 * dp
                }) {
                    self.scale(if self.zoom >= 64.0 { 0.5 } else { 2.5 }, x, y);
                    self.tap = None;
                } else {
                    self.tap = Some((now, x, y));
                }
            }
            2 if self.drag.is_some() => {
                let (px, py) = self.drag.replace((x, y)).unwrap();
                self.shift.0 += x - px;
                self.shift.1 += y - py;
                if self
                    .tap
                    .is_some_and(|(_, tx, ty)| (x - tx).hypot(y - ty) > 6.0 * dp)
                {
                    self.tap = None;
                }
            }
            1 | 3 if self.drag.is_some() => self.drag = None,
            10 => {
                let previous = self.pinch.replace((x, y)).unwrap_or((x, y));
                self.focus = previous;
                self.tap = None;
                self.drag = None;
            }
            11 => {
                self.scale(x, self.focus.0, self.focus.1);
                if let Some((fx, fy)) = self.pinch {
                    self.shift.0 += fx - self.focus.0;
                    self.shift.1 += fy - self.focus.1;
                }
            }
            _ => return false,
        }
        true
    }
}

fn centered(
    list: &mut DrawList,
    atlas: &mut TextureAtlas,
    r: Rect,
    label: &str,
    size: f32,
    bold: bool,
    color: Rgba,
) {
    let (w, h) = measure_text_w(atlas, label, size, bold, r.w);
    list.text(
        atlas,
        label,
        r.x + (r.w - w).max(0.0) * 0.5,
        r.y + (r.h - h) * 0.5,
        size,
        bold,
        r.w,
        1,
        0,
        color,
    );
}

fn picture(list: &mut DrawList, atlas: &TextureAtlas, rect: Rect, id: u64) {
    if atlas.has_thumb(id) {
        let tex = &atlas.thumbs[&id];
        let scale = (rect.w / tex.width as f32).min(rect.h / tex.height as f32);
        let (w, h) = (tex.width as f32 * scale, tex.height as f32 * scale);
        list.thumb(
            Rect::new(
                rect.x + (rect.w - w) * 0.5,
                rect.y + (rect.h - h) * 0.5,
                w,
                h,
            ),
            id,
            Rgba::WHITE,
            0.0,
            2.0,
            false,
        );
    }
}

fn wing_rows(slot: i32, width: i32, height: i32) -> i32 {
    let rows = match slot {
        22 | 43 | 44 => 7,
        34 | 39 | 45 => 6,
        40 => 14,
        -9 if height % 9 == 0 && (width / 2..=width * 2).contains(&(height / 9)) => return 9,
        _ => 4,
    };
    if height >= 124 && height % rows == 0 {
        rows
    } else {
        1
    }
}

fn player(
    list: &mut DrawList,
    atlas: &TextureAtlas,
    item: &SaveItem,
    rect: Rect,
    trial: bool,
    fallback: Rgba,
) {
    if !trial && atlas.has_thumb(item.sprite) {
        picture(list, atlas, rect, item.sprite);
        return;
    }
    if !atlas.has_thumb(item.layers[0]) {
        list.icon(
            center_square(rect, rect.h * (66. / 73.)),
            icon_id::USER,
            fallback,
        );
        return;
    }
    list.push_scissor(rect);
    let (slot, wing) = item.wings[trial as usize];
    let mut bounds = (7., 10., 33., 54.);
    let mut frame_wing = None;
    if let Some(tex) = atlas.thumbs.get(&wing) {
        let rows = wing_rows(slot, tex.width, tex.height);
        let (w, h) = (tex.width as f32, tex.height as f32 / rows as f32);
        let x = match slot {
            -9 => 18.,
            28 | 45 => 20.,
            5 | 27 => 15.,
            43 => 6.,
            _ => 11.,
        } - w * 0.5;
        let y = match slot {
            -9 => 26.,
            22 => 51.,
            28 => 44.,
            45 => 47.,
            5 => 23.,
            43 => 20.,
            _ => 27.,
        } - h * 0.5;
        bounds = (x.min(7.), y.min(10.), (x + w).max(33.), (y + h).max(54.));
        frame_wing = Some((x, y, w, h, rows));
    }
    let (left, top, right, bottom) = bounds;
    let scale = (rect.w / (right - left)).min(rect.h / (bottom - top));
    let ox = rect.x + (rect.w - (left + right) * scale) * 0.5;
    let oy = rect.y + (rect.h - (top + bottom) * scale) * 0.5;
    if let Some((x, y, w, h, rows)) = frame_wing {
        list.sprite_frame(
            Rect::new(ox + x * scale, oy + y * scale, w * scale, h * scale),
            wing,
            [0., 0., 1., 1. / rows as f32],
            Rgba::WHITE,
        );
    }
    let frame = Rect::new(ox, oy, 40. * scale, 56. * scale);
    let mut draw = |layer: usize, tint: usize| {
        let id = item.layers[layer];
        if atlas.has_thumb(id) {
            let color = item
                .colors
                .get(tint)
                .map(|&c| Rgba::from_rgb_hex(c, 1.0))
                .unwrap_or(Rgba::WHITE);
            let tex = &atlas.thumbs[&id];
            if tex.width == 360 && tex.height == 224 {
                // Composite armor and clothing sheets use the back arm, torso, then front arm cells.
                for cell in [26, 35, if item.female { 1 } else { 0 }, 2, 9] {
                    let u = (cell % 9) as f32 / 9.;
                    let v = (cell / 9) as f32 / 4.;
                    list.sprite_frame(frame, id, [u, v, u + 1. / 9., v + 0.25], color);
                }
            } else {
                let height = tex.height.min(56) as f32;
                let width = tex.width as f32;
                let part = Rect::new(
                    ox + (20. - width * 0.5) * scale,
                    oy + (56. - height) * scale,
                    width * scale,
                    height * scale,
                );
                list.sprite_frame(part, id, [0., 0., 1., height / tex.height as f32], color);
            }
        }
    };
    draw(18, 7); // Back
    if atlas.has_thumb(item.layers[17]) {
        draw(17, 7);
    } else {
        draw(10, 0);
        draw(11, 5);
        draw(12, 6);
    }
    draw(19, 7); // Shoes
    draw(3, 0);
    if atlas.has_thumb(item.layers[16]) {
        draw(5, 0);
        draw(7, 0);
        draw(9, 0);
        draw(16, 7);
        if atlas.thumbs[&item.layers[16]].width == 40 {
            draw(20, 7);
        }
    } else {
        for (i, c) in [(4, 4), (5, 0), (6, 3), (7, 0), (8, 4), (9, 0), (13, 3)] {
            draw(i, c);
        }
    }
    draw(21, 7); // Waist
    draw(22, 7); // Neck
    draw(0, 0);
    draw(1, 7);
    draw(2, 1);
    if atlas.has_thumb(item.layers[15]) {
        draw(15, 7);
    } else {
        draw(14, 2);
    }
    for layer in 23..=25 {
        draw(layer, 7);
    } // Face, shield, front
    list.pop_scissor();
}

fn divider(list: &mut DrawList, p: &ThemePalette, x: f32, y: f32, dp: f32) {
    list.rect_rounded(
        Rect::new(x, y - 36.0 * dp, dp, 72.0 * dp),
        0.0,
        2.0,
        p.outline,
    );
}

#[allow(clippy::too_many_arguments)]
pub fn cards(
    ctrl: &mut UiController,
    _state: &UiState,
    s: &SavesState,
    p: &ThemePalette,
    body: Rect,
    dp: f32,
    atlas: &mut TextureAtlas,
    list: &mut DrawList,
) -> f32 {
    let body = body.inset(4. * dp, 0.);
    let start = body.y - ctrl.scroll_y + 6. * dp;
    let mut y = start;
    let l = &s.labels;
    if s.loading && s.expanded.is_empty() && s.items.is_empty() {
        spinner(
            list,
            ctrl.ui_time,
            body.x + 10. * dp,
            y + 32. * dp,
            dp,
            p.primary,
        );
        list.text(
            atlas,
            &s.status,
            body.x + 30. * dp,
            y + 22. * dp,
            13. * dp,
            false,
            body.w - 30. * dp,
            1,
            0,
            p.on_surface,
        );
        return 76. * dp;
    }
    if !s.status.is_empty() && s.expanded.is_empty() {
        let r = Rect::new(body.x, y, body.w, 60.0 * dp);
        list.rect_bordered(r, 11.0 * dp, 2.0, p.surface, p.outline, dp);
        list.text(
            atlas,
            &s.status,
            r.x + 14.0 * dp,
            r.y + 18.0 * dp,
            13.0 * dp,
            false,
            r.w - 105.0 * dp,
            2,
            0,
            if s.error { p.error } else { p.on_surface },
        );
        if s.error {
            let b = Rect::new(r.right() - 82.0 * dp, r.y + 6.0 * dp, 78.0 * dp, 48.0 * dp);
            ctrl.push_hit(2400, b, "saves.refresh", true);
            centered(list, atlas, b, &l[18], 13.0 * dp, true, p.primary);
        }
        y += r.h + 7.0 * dp;
        if s.error {
            return y - start + 12. * dp;
        }
    }
    // Off-screen cards still need the wrapped height for scrolling, but all share this text.
    let mut wrapped_hint = None;
    for (i, item) in s.items.iter().enumerate() {
        let id = 100000 + i as u32 * 20;
        let compact = body.w < 635.0 * dp;
        let offline = s.is_player && item.readable && !item.snapshot;
        let inline = !compact && !item.partial && s.inline_hint;
        let (hint, extra) = if offline && !inline {
            let (text, height) = wrapped_hint.get_or_insert_with(|| {
                let text = format!("{}  ·  {}", l[16], l[17]);
                let height =
                    measure_text_multiline(atlas, &text, 11. * dp, false, body.w - 22. * dp, 5)
                        .1
                        .max(15. * dp);
                (text, 5. * dp + height)
            });
            (text.as_str(), *height)
        } else {
            ("", 0.)
        };
        let identity_h = if s.is_player {
            if item.readable {
                129.
            } else {
                114.
            }
        } else if compact {
            78.
        } else {
            99.
        } * dp;
        let h = identity_h + extra + if compact { 97. } else { 14. } * dp;
        let r = Rect::new(body.x, y, body.w, h);
        y += h + 7.0 * dp;
        if r.bottom() < body.y || r.y > body.bottom() {
            continue;
        }
        let inner = r.inset(5.0 * dp, 7.0 * dp);
        let cy = inner.y + identity_h * 0.5;
        let iw = if compact {
            inner.w
        } else if s.is_player {
            inner.w * 86.0 / 199.5
        } else {
            inner.w * 126.0 / 199.5
        };
        let name_w = iw
            * if s.is_player {
                34.0 / 86.0
            } else {
                42.0 / 126.0
            };
        list.rect_bordered(
            r,
            11.0 * dp,
            2.0,
            p.surface,
            if item.selected { p.primary } else { p.outline },
            if item.selected { 2.0 * dp } else { dp },
        );
        if item.selected {
            list.rect_rounded(r, 11.0 * dp, 2.0, p.primary.with_alpha(0.07));
        }
        ctrl.push_hit(id, r, format!("saves.select:{}", item.file), !s.loading);
        let identity = Rect::new(inner.x, inner.y, name_w, identity_h);
        divider(list, p, identity.right(), cy, dp);
        let x = identity.right() + 5.0 * dp;
        if s.is_player {
            ctrl.push_hit(
                id + 1,
                identity,
                format!("saves.open:1:{}", item.file),
                item.readable && !s.loading,
            );
            let mark = if item.selected {
                measure_text_w(atlas, "✓ ", 15. * dp, true, name_w).0
            } else {
                0.
            };
            let name_width = (name_w - mark).max(1.);
            let tw = measure_text_w(atlas, &item.name, 15. * dp, true, name_width)
                .0
                .min(name_width);
            let tx = inner.x + (name_w - tw - mark) * 0.5;
            if item.selected {
                centered(
                    list,
                    atlas,
                    Rect::new(tx, inner.y, mark, 20. * dp),
                    "✓ ",
                    15. * dp,
                    true,
                    p.primary,
                );
            }
            centered(
                list,
                atlas,
                Rect::new(tx + mark, inner.y, tw.max(1.), 20. * dp),
                &item.name,
                15. * dp,
                true,
                p.on_surface,
            );
            player(
                list,
                atlas,
                item,
                Rect::new(
                    inner.x + 0.03 * name_w,
                    inner.y + 24.0 * dp,
                    0.94 * name_w,
                    73.0 * dp,
                ),
                false,
                p.on_surface_variant,
            );
            picture(
                list,
                atlas,
                Rect::new(
                    inner.x + name_w * 0.5 - 39.0 * dp,
                    inner.y + 97.0 * dp,
                    78.0 * dp,
                    17.0 * dp,
                ),
                s.art[0],
            );
            centered(
                list,
                atlas,
                Rect::new(inner.x, inner.y + 114.0 * dp, name_w, 15.0 * dp),
                &if item.readable {
                    format!("{} ›", l[9])
                } else {
                    String::new()
                },
                11.0 * dp,
                true,
                p.primary,
            );
            let cy = cy
                - if item.partial || !item.readable {
                    8. * dp
                } else {
                    0.
                };
            let cell_w = (iw - name_w - 15.0 * dp) * 0.5;
            for j in 0..2 {
                let col = x + j as f32 * (cell_w + 5.0 * dp);
                let bar = Rect::new(col, cy - 36.0 * dp, cell_w, 30.0 * dp);
                list.rect_rounded(bar, 8.0 * dp, 2.0, Rgba::from_rgb_hex(0x26304e, 1.0));
                let (value, unit) = if j == 0 {
                    (&item.hp_or_date, "HP")
                } else {
                    (&item.mp_or_seed, "MP")
                };
                let size = if value.len() > 3 { 11. } else { 14. } * dp;
                let uw = measure_text_w(atlas, unit, 9. * dp, false, cell_w).0;
                let tw = measure_text_w(atlas, value, size, true, cell_w)
                    .0
                    .min((cell_w - uw - 22. * dp).max(1.));
                let bx = bar.x + ((cell_w - tw - uw - 22. * dp) * 0.5).max(0.);
                let icon = Rect::new(bx, bar.y + 6.5 * dp, 17. * dp, 17. * dp);
                if atlas.has_thumb(s.art[7 + j]) {
                    picture(list, atlas, icon, s.art[7 + j]);
                } else {
                    centered(
                        list,
                        atlas,
                        icon,
                        if j == 0 { "♥" } else { "★" },
                        11. * dp,
                        true,
                        Rgba::WHITE,
                    );
                }
                centered(
                    list,
                    atlas,
                    Rect::new(bx + 19. * dp, bar.y, tw, bar.h),
                    value,
                    size,
                    true,
                    Rgba::WHITE,
                );
                centered(
                    list,
                    atlas,
                    Rect::new(bx + 22. * dp + tw, bar.y, uw, bar.h),
                    unit,
                    9. * dp,
                    false,
                    Rgba::WHITE,
                );
                centered(
                    list,
                    atlas,
                    Rect::new(col, cy + 2.0 * dp, cell_w, 16.0 * dp),
                    &l[10 + j],
                    10.0 * dp,
                    false,
                    p.on_surface_variant,
                );
                centered(
                    list,
                    atlas,
                    Rect::new(col, cy + 20.0 * dp, cell_w, 19.0 * dp),
                    if j == 0 {
                        &item.difficulty
                    } else {
                        &item.duration_or_size
                    },
                    if j == 1 && item.duration_or_size.len() > 9 {
                        11. * dp
                    } else {
                        13. * dp
                    },
                    true,
                    p.on_surface,
                );
            }
            if item.partial || !item.readable {
                centered(
                    list,
                    atlas,
                    Rect::new(x, cy + 39. * dp, iw - name_w - 10. * dp, 16. * dp),
                    if item.readable {
                        &l[31]
                    } else {
                        &item.dimensions
                    },
                    10. * dp,
                    false,
                    p.error,
                );
            }
            if offline {
                let hx = if inline { x } else { inner.x + 6. * dp };
                let hy = if inline {
                    inner.y + 114. * dp
                } else {
                    inner.bottom() - extra + 5. * dp
                };
                let max = inner.right() - hx - 6. * dp;
                if inline {
                    let label_w = list
                        .text(atlas, &l[16], hx, hy, 11. * dp, true, max, 1, 0, p.primary)
                        .0;
                    list.text(
                        atlas,
                        &format!("  ·  {}", l[17]),
                        hx + label_w,
                        hy,
                        11. * dp,
                        false,
                        max - label_w,
                        1,
                        0,
                        p.on_surface_variant,
                    );
                } else {
                    list.text(
                        atlas,
                        hint,
                        hx,
                        hy,
                        11. * dp,
                        false,
                        max,
                        5,
                        0,
                        p.on_surface_variant,
                    );
                }
            }
        } else {
            let selected_title = item.selected.then(|| format!("✓ {}", item.name));
            let title = selected_title.as_deref().unwrap_or(&item.name);
            let title_size = if compact { 12. } else { 15. } * dp;
            let lines = if compact { 2 } else { 1 };
            let th =
                measure_text_multiline(atlas, title, title_size, true, name_w - 6. * dp, lines).1;
            let ty = cy - (th + if compact { 53. } else { 62. } * dp) * 0.5;
            list.text(
                atlas,
                title,
                inner.x + 3. * dp,
                ty,
                title_size,
                true,
                name_w - 6. * dp,
                lines,
                1,
                p.on_surface,
            );
            let sz = if !atlas.has_thumb(item.sprite) {
                46.
            } else if compact {
                48.0
            } else {
                57.0
            } * dp;
            let image = Rect::new(inner.x + (name_w - sz) * 0.5, ty + th + 5.0 * dp, sz, sz);
            if atlas.has_thumb(item.sprite) {
                picture(list, atlas, image, item.sprite);
            } else {
                list.icon(image, icon_id::WALLPAPER, p.on_surface);
            }
            let info_w = iw * 40.0 / 126.0 - 10.0 * dp;
            centered(
                list,
                atlas,
                Rect::new(x, cy - 24.0 * dp, info_w, 19.0 * dp),
                &format!("{}  {}", l[12], item.hp_or_date),
                11.0 * dp,
                false,
                p.on_surface_variant,
            );
            if item.readable {
                let label = format!(
                    "{}  {}",
                    l[13],
                    if item.mp_or_seed.is_empty() {
                        "—"
                    } else {
                        &item.mp_or_seed
                    }
                );
                let sw = (measure_text_w(atlas, &label, 11. * dp, true, info_w).0 + 12. * dp)
                    .min(info_w);
                let seed = Rect::new(x + (info_w - sw) * 0.5, cy + 3. * dp, sw, 25. * dp);
                list.rect_rounded(seed, 6. * dp, 2., p.primary.with_alpha(0.08));
                ctrl.push_hit(
                    id + 1,
                    seed,
                    format!("saves.copy:{}", item.file),
                    !s.loading && !item.mp_or_seed.is_empty(),
                );
                centered(
                    list,
                    atlas,
                    seed.inset(6. * dp, 0.),
                    &label,
                    11. * dp,
                    true,
                    p.primary,
                );
            } else {
                list.text(
                    atlas,
                    &item.dimensions,
                    x,
                    cy + 3. * dp,
                    10. * dp,
                    false,
                    info_w,
                    3,
                    1,
                    p.error,
                );
            }
            for j in 0..2 {
                let col = inner.x + iw * (if j == 0 { 82.0 } else { 100.0 }) / 126.0;
                let cw = iw * (if j == 0 { 18.0 } else { 26.0 }) / 126.0;
                centered(
                    list,
                    atlas,
                    Rect::new(col, cy - 22.0 * dp, cw, 16.0 * dp),
                    &l[if j == 0 { 10 } else { 14 }],
                    10.0 * dp,
                    false,
                    p.on_surface_variant,
                );
                centered(
                    list,
                    atlas,
                    Rect::new(col, cy + 3.0 * dp, cw, 20.0 * dp),
                    if j == 0 {
                        &item.difficulty
                    } else {
                        &item.duration_or_size
                    },
                    if j == 1 && item.duration_or_size.len() > 9 {
                        11. * dp
                    } else {
                        13. * dp
                    },
                    true,
                    if j == 0 && item.special {
                        p.error
                    } else {
                        p.on_surface
                    },
                );
            }
        }
        let (ax, ay, aw) = if compact {
            list.rect_rounded(
                Rect::new(inner.x, inner.y + identity_h + 5.0 * dp, inner.w, dp),
                0.0,
                2.0,
                p.outline,
            );
            (inner.x, inner.y + identity_h + 46.0 * dp, inner.w)
        } else {
            divider(list, p, inner.x + iw, cy, dp);
            (inner.x + iw, cy, inner.w - iw)
        };
        let original_clip = ctrl.hit_clip;
        let controls = Rect::new(ax, ay - 36. * dp, aw, 72. * dp);
        let (ax, aw) = if compact && s.is_player {
            let width = aw.max(426. * dp);
            let dx = ctrl.save_view.scroll(id, controls, width, controls.h).0;
            ctrl.hit_clip =
                Some(UiController::clip_rect(controls, original_clip).unwrap_or_default());
            list.push_scissor(controls);
            (ax - dx, width)
        } else {
            (ax, aw)
        };
        let n = if s.is_player { 5 } else { 1 };
        let left = aw
            * if s.is_player {
                73.0 / 113.5
            } else if compact {
                16.0 / 56.5
            } else {
                33.0 / 73.5
            };
        divider(list, p, ax + left, ay, dp);
        for j in 0..n + 3 {
            let width = if j < n {
                left / n as f32
            } else {
                (aw - left) / 3.0
            };
            let col = if j < n {
                ax + j as f32 * width
            } else {
                ax + left + (j - n) as f32 * width
            };
            let (index, icon, action, enabled) = if j < n {
                let bank = [0, 5, 6, 8, 7][j];
                (
                    if s.is_player { j } else { 15 },
                    if s.is_player {
                        [1, 9, 10, 11, 12][j]
                    } else {
                        6
                    },
                    format!("saves.open:{bank}:{}", item.file),
                    item.readable,
                )
            } else if j == n {
                (
                    if item.favorite { 6 } else { 5 },
                    if item.favorite { 3 } else { 2 },
                    format!("saves.favorite:{}", item.file),
                    true,
                )
            } else if j == n + 1 {
                (7, 4, format!("saves.rename:{}", item.file), item.can_rename)
            } else {
                (8, 5, format!("saves.delete:{}", item.file), true)
            };
            let enabled =
                enabled && !s.loading && (s.editable || (index == 8 && item.favorite) || j < n);
            let button = Rect::new(col, ay - 35.0 * dp, width, 70.0 * dp);
            let press = ctrl.push_hit(id + 2 + j as u32, button, action, enabled);
            let box_r = Rect::new(
                col + (width - 38.0 * dp) * 0.5,
                ay - 30.0 * dp,
                38.0 * dp,
                38.0 * dp,
            );
            let accent = match index {
                8 => p.error,
                6 => Rgba::from_rgb_hex(0xbf8522, 1.0),
                _ => p.primary,
            };
            if index != 15 {
                list.rect_bordered(
                    box_r,
                    9.0 * dp,
                    2.0,
                    p.surface,
                    if j < n {
                        p.outline
                    } else {
                        accent.with_alpha(0.38)
                    },
                    dp,
                );
            }
            if !atlas.has_thumb(s.art[icon]) {
                let short = l[index].chars().next().unwrap_or('?').to_string();
                centered(list, atlas, box_r, &short, 14. * dp, true, accent);
            }
            picture(
                list,
                atlas,
                center_square(
                    box_r,
                    ((if s.is_player && j < n { 29. } else { 28. }) - press * 2.0) * dp,
                ),
                s.art[icon],
            );
            let tint = if !enabled {
                p.on_surface_variant.with_alpha(0.6)
            } else if index == 8 || index == 15 {
                accent
            } else {
                p.on_surface
            };
            let size = if l[index].chars().count() >= 5 {
                9.
            } else {
                10.
            } * dp;
            list.text(
                atlas,
                &l[index],
                col,
                ay + 14. * dp,
                size,
                false,
                width,
                2,
                1,
                tint,
            );
        }
        if compact && s.is_player {
            list.pop_scissor();
            ctrl.hit_clip = original_clip;
        }
    }
    y - start + 5.0 * dp
}

// Include the eight currency/ammo slots. Keep the original content index for hit actions
// and the first match for duplicate slots, just like the previous linear search.
fn slot_indices(contents: &[StoredItem]) -> [usize; 58] {
    let mut indices = [usize::MAX; 58];
    for (i, item) in contents.iter().enumerate() {
        if let Some(entry) = indices.get_mut(item.slot as usize) {
            *entry = (*entry).min(i);
        }
    }
    indices
}

fn slot(row: i32, col: i32, bag: bool, horizontal: bool) -> Option<i32> {
    if bag && col >= 10 {
        return (row > 0).then_some(50 + (col - 10) * 4 + row - 1);
    }
    Some(if bag && !horizontal {
        col * 5 + row
    } else {
        row * (if bag { 10 } else { 8 }) + col
    })
}

#[allow(clippy::too_many_arguments)]
pub fn panel(
    ctrl: &mut UiController,
    s: &SavesState,
    p: &ThemePalette,
    w: f32,
    h: f32,
    dp: f32,
    atlas: &mut TextureAtlas,
    list: &mut DrawList,
) {
    if matches!(s.group, -3 | -4) {
        import_menu(ctrl, s, p, Rect::new(0., 0., w, h), dp, atlas, list);
        return;
    }
    let Some(item) = s.items.iter().find(|item| item.file == s.expanded) else {
        return;
    };
    let l = &s.labels;
    let full = Rect::new(0.0, 0.0, w, h);
    if s.group < 0 {
        edit_dialog(ctrl, s, item, p, full, dp, atlas, list);
        return;
    }
    if !s.is_player {
        let bar = 44.0 * dp;
        let area = Rect::new(0.0, bar, w, (h - bar).max(1.0));
        list.rect_rounded(full, 0.0, 2.0, Rgba::from_rgb_hex(0x101724, 1.0));
        list.rect_rounded(
            Rect::new(0.0, 0.0, w, bar),
            0.0,
            2.0,
            Rgba::from_rgb_hex(0x192438, 1.0),
        );
        let back = Rect::new(12.0 * dp, 0.0, 44.0 * dp, bar);
        ctrl.push_hit(8100, back, "saves.close", true);
        centered(list, atlas, back, "←", 23.0 * dp, true, Rgba::WHITE);
        let tint = Rgba::from_rgb_hex(0xb8c8e2, 1.);
        if s.loading || s.error || !atlas.set_map(&s.map_path, s.map_size) {
            let message = if s.status.is_empty() {
                &l[49]
            } else {
                &s.status
            };
            list.text(
                atlas,
                &item.name,
                back.right(),
                12. * dp,
                15. * dp,
                true,
                w - back.right() - 8. * dp,
                1,
                0,
                Rgba::WHITE,
            );
            centered(list, atlas, area, message, 14. * dp, false, tint);
            if s.loading {
                spinner(
                    list,
                    ctrl.ui_time,
                    w * 0.5,
                    area.y + area.h * 0.5 - 34. * dp,
                    dp,
                    tint,
                );
            }
            return;
        }
        let compact = w <= area.h;
        let mut x = w - 12.0 * dp;
        for (i, (label, command, width)) in [
            (l[26].as_str(), "spawn", 63.0),
            (l[25].as_str(), "all", 52.0),
            ("+", "+", 38.0),
            ("−", "-", 38.0),
        ]
        .iter()
        .enumerate()
        {
            let size = if *command == "+" || *command == "-" {
                17.
            } else {
                11.
            } * dp;
            let width = (measure_text_w(atlas, label, size, false, *width * dp).0 + 12. * dp)
                .max(35. * dp)
                + 4. * dp;
            x -= width;
            let r = Rect::new(x, 4.0 * dp, width - 4.0 * dp, bar - 8.0 * dp);
            ctrl.push_hit(8101 + i as u32, r, format!("saveview:{command}"), true);
            list.rect_rounded(r, 9.0 * dp, 2.0, Rgba::from_rgb_hex(0x2b3d58, 1.));
            centered(
                list,
                atlas,
                r,
                label,
                size,
                false,
                Rgba::from_rgb_hex(0xe2edff, 1.),
            );
        }
        let view = &mut ctrl.save_view;
        if view.map.w != area.w || view.map.h != area.h {
            view.command("all");
        }
        view.map = area;
        view.zoom = view.zoom.max(1.0);
        let tint = Rgba::from_rgb_hex(0xb8c8e2, 1.0);
        centered(
            list,
            atlas,
            Rect::new(x - 44.0 * dp, 0.0, 44.0 * dp, bar),
            &format!("{:.0}×", view.zoom),
            12.0 * dp,
            false,
            tint,
        );
        let title_width = (x - back.right() - 44. * dp).max(1.);
        let dimensions = format!("   {}", item.dimensions);
        let dims_width = if compact {
            0.
        } else {
            measure_text_w(atlas, &dimensions, 11. * dp, false, title_width)
                .0
                .min((title_width - 36. * dp).max(0.))
        };
        let name_width = (title_width - dims_width).max(1.);
        let used = list
            .text(
                atlas,
                &item.name,
                back.right(),
                12. * dp,
                15. * dp,
                true,
                name_width,
                1,
                0,
                Rgba::WHITE,
            )
            .0
            .min(name_width);
        if dims_width > 0. {
            list.text(
                atlas,
                &dimensions,
                back.right() + used,
                15. * dp,
                11. * dp,
                false,
                dims_width,
                1,
                0,
                tint,
            );
        }
        let (world_w, world_h) = s.map_size;
        let ratio = world_h as f32 / world_w as f32;
        let width = w.min(area.h / ratio);
        view.spawn = ((0.5 - s.spawn.0) * width, (0.5 - s.spawn.1) * width * ratio);
        let mw = width * view.zoom;
        let mh = mw * ratio;
        let mx = ((mw - w) * 0.5).max(0.0);
        let my = ((mh - area.h) * 0.5).max(0.0);
        view.shift = (view.shift.0.clamp(-mx, mx), view.shift.1.clamp(-my, my));
        list.push_scissor(area);
        let ox = (w - mw) * 0.5 + view.shift.0;
        let oy = bar + (area.h - mh) * 0.5 + view.shift.1;
        let scale = mw / world_w as f32;
        let mut id = MAP_TEXTURE;
        for tx in (0..world_w).step_by(MAP_BLOCK as usize) {
            for ty in (0..world_h).step_by(MAP_BLOCK as usize) {
                let x = (ox + tx as f32 * scale).round();
                let y = (oy + ty as f32 * scale).round();
                let right = (ox + (tx + MAP_BLOCK).min(world_w) as f32 * scale).round();
                let bottom = (oy + (ty + MAP_BLOCK).min(world_h) as f32 * scale).round();
                if right > 0. && bottom > bar && x < w && y < h && right > x && bottom > y {
                    list.thumb(
                        Rect::new(x, y, right - x, bottom - y),
                        id,
                        Rgba::WHITE,
                        0.,
                        2.,
                        false,
                    );
                }
                id += 1;
            }
        }
        list.pop_scissor();
        if view.zoom == 1. || s.partial {
            let label = &l[if s.partial {
                31
            } else if s.cached {
                47
            } else {
                48
            }];
            let sw = (measure_text_w(atlas, label, 11. * dp, false, w - 24. * dp).0 + 16. * dp)
                .min(w - 8. * dp);
            let chip = Rect::new((w - sw) * 0.5, bar + 4. * dp, sw, 22. * dp);
            list.rect_rounded(chip, 8. * dp, 2., Rgba::from_rgb_hex(0x101724, 0.8));
            centered(
                list,
                atlas,
                chip.inset(8. * dp, 0.),
                label,
                11. * dp,
                false,
                Rgba::from_rgb_hex(if s.partial { 0xffc379 } else { 0x8de3ce }, 1.),
            );
        }
        if view.zoom == 1.0 && area.h - mh > 64.0 * dp {
            centered(
                list,
                atlas,
                Rect::new(0.0, h - 30.0 * dp, w, 26.0 * dp),
                &l[27],
                11.0 * dp,
                false,
                tint,
            );
        }
        return;
    }

    let equipment = s.group == 1;
    let bag = s.group == 0;
    let bank = match s.group {
        5 => 1,
        6 => 2,
        8 => 3,
        7 => 4,
        _ => 0,
    };
    let capacity = if bag { 50 } else { 40 };
    let compact = w <= 480. * dp;
    let width = if compact {
        w
    } else {
        (w - 28. * dp).min(980. * dp)
    };
    let height = if compact {
        h * 0.94
    } else {
        (h - 24. * dp).min(640. * dp)
    };
    let modal = Rect::new(
        (w - width) * 0.5,
        if compact {
            h - height
        } else {
            (h - height) * 0.5
        },
        width,
        height,
    );
    let inside = if equipment {
        modal.inset(14. * dp, 8. * dp)
    } else {
        modal.inset(15. * dp, 10. * dp)
    };
    list.rect_rounded(full, 0.0, 2.0, Rgba::from_rgb_hex(0x000000, 0.56));
    ctrl.push_hit(8200, full, "saves.close", true);
    ctrl.push_hit(8201, modal, "", true);
    modal_background(ctrl, list, p, modal, dp);
    let header = Rect::new(inside.x, inside.y, inside.w, 48.0 * dp);
    let close = Rect::new(inside.right() - 42.0 * dp, inside.y, 42.0 * dp, header.h);
    ctrl.push_hit(8202, close, "saves.close", true);
    centered(list, atlas, close, "×", 24.0 * dp, false, p.on_surface);
    let count = s.contents.iter().filter(|i| i.slot < capacity).count();
    let caption = if s.loading {
        String::new()
    } else if equipment {
        l[24].clone()
    } else {
        format!("{count} / {capacity}")
    };
    centered(
        list,
        atlas,
        Rect::new(close.x - 78.0 * dp, inside.y, 78.0 * dp, header.h),
        &caption,
        13.0 * dp,
        false,
        p.primary,
    );
    let mut tx = inside.x;
    if !equipment {
        picture(
            list,
            atlas,
            Rect::new(tx, inside.y + 6.0 * dp, 30.0 * dp, 30.0 * dp),
            s.art[[1, 9, 10, 11, 12][bank]],
        );
        tx += 37.0 * dp;
    }
    let title = &l[if equipment { 23 } else { bank }];
    let title_w = measure_text_w(atlas, title, 17.0 * dp, true, inside.w * 0.38).0;
    list.text(
        atlas,
        title,
        tx,
        inside.y + 9.0 * dp,
        17.0 * dp,
        true,
        inside.w * 0.38,
        1,
        0,
        p.on_surface,
    );
    list.text(
        atlas,
        &format!("  ·  {}", item.name),
        tx + title_w,
        inside.y + 11.0 * dp,
        14.0 * dp,
        false,
        (close.x - 80.0 * dp - tx - title_w).max(1.0),
        1,
        0,
        p.on_surface_variant,
    );
    list.rect_rounded(
        Rect::new(inside.x, header.bottom(), inside.w, dp),
        0.0,
        2.0,
        p.outline,
    );
    let top = header.bottom() + if s.partial { 25.0 * dp } else { 8.0 * dp };
    if s.partial {
        list.text(
            atlas,
            &l[31],
            inside.x,
            header.bottom() + 3.0 * dp,
            11.0 * dp,
            false,
            inside.w,
            1,
            0,
            p.error,
        );
    }
    let content = Rect::new(
        inside.x,
        top,
        inside.w,
        (inside.bottom() - top - 6. * dp).max(1.),
    );
    if s.loading || s.error {
        centered(
            list,
            atlas,
            content,
            &s.status,
            13. * dp,
            false,
            if s.error { p.error } else { p.on_surface },
        );
        if s.loading {
            spinner(
                list,
                ctrl.ui_time,
                w * 0.5,
                content.y + content.h * 0.5 - 25. * dp,
                dp,
                p.primary,
            );
        }
        return;
    }
    let narrow = content.w < if equipment { 560. } else { 525. } * dp;
    let left = if equipment && s.contents.is_empty() {
        content
    } else if narrow {
        Rect::new(
            content.x,
            top,
            content.w,
            if equipment {
                (content.h - 8. * dp) * 1.25 / 2.25
            } else {
                content.h / 1.8
            },
        )
    } else {
        Rect::new(
            content.x,
            top,
            if equipment {
                (content.w - 20. * dp) * 1.97 / 3.22 + 10. * dp
            } else {
                (content.w - 12.0 * dp) * 2.5 / 3.5
            },
            content.h,
        )
    };
    let gap = if narrow {
        if equipment {
            8. * dp
        } else {
            0.
        }
    } else if equipment {
        10. * dp
    } else {
        12. * dp
    };
    let info = if narrow {
        Rect::new(
            content.x,
            left.bottom() + gap,
            content.w,
            content.bottom() - left.bottom() - gap,
        )
    } else {
        Rect::new(
            left.right() + gap,
            top,
            content.right() - left.right() - gap,
            content.h,
        )
    };
    let active = ctrl.save_view.selected;
    if equipment {
        equipment_view(ctrl, s, item, p, left, narrow, dp, atlas, list);
        if s.contents.is_empty() {
            return;
        }
    } else {
        let indices = slot_indices(&s.contents);
        let cols = if bag { 12 } else { 8 };
        let cell = (left.w / cols as f32)
            .min(left.h / 5.)
            .floor()
            .clamp(28. * dp, 56. * dp);
        let (gw, gh) = (cell * cols as f32, cell * 5.);
        let (dx, dy) = ctrl.save_view.scroll(2, left, gw, gh);
        let ox = left.x + (left.w - gw).max(0.) * 0.5 - dx;
        let oy = left.y + (left.h - gh).max(0.) * 0.5 - dy;
        list.push_scissor(left);
        ctrl.hit_clip = Some(left);
        for row in 0..5 {
            for col in 0..cols {
                let r = Rect::new(ox + col as f32 * cell, oy + row as f32 * cell, cell, cell)
                    .inset(1.5 * dp, 1.5 * dp);
                let Some(index) = slot(row, col, bag, s.horizontal) else {
                    centered(
                        list,
                        atlas,
                        r,
                        &l[(col + 11) as usize],
                        10.0 * dp,
                        false,
                        p.on_surface_variant,
                    );
                    continue;
                };
                let i = indices[index as usize];
                let found = s.contents.get(i);
                let selected = found.is_some() && i == active;
                let alpha = if selected {
                    0.2
                } else if bag && index < 10 {
                    0.11
                } else {
                    0.06
                };
                list.rect_bordered(
                    r,
                    7.0 * dp,
                    2.0,
                    p.primary.with_alpha(alpha),
                    if selected { p.primary } else { p.outline },
                    if selected { 2.0 * dp } else { dp },
                );
                if let Some(v) = found {
                    ctrl.push_hit(8500 + index as u32, r, format!("saveview:{i}"), true);
                    item_icon(list, atlas, center_square(r, cell * 0.66), v, p.primary);
                    if v.favorite {
                        picture(
                            list,
                            atlas,
                            Rect::new(r.x, r.y, 10.0 * dp, 10.0 * dp),
                            s.art[3],
                        );
                    }
                    if v.stack > 1 {
                        let count = v.stack.to_string();
                        let size = if v.stack > 999 { 8.0 * dp } else { 10.0 * dp };
                        let tw = measure_text_w(atlas, &count, size, true, r.w).0 + 3.0 * dp;
                        let badge =
                            Rect::new(r.right() - tw, r.bottom() - 13.0 * dp, tw, 13.0 * dp);
                        list.rect_rounded(badge, 3.0 * dp, 2.0, Rgba::from_rgb_hex(0x202d47, 0.8));
                        centered(list, atlas, badge, &count, size, true, Rgba::WHITE);
                    }
                }
            }
        }
        list.pop_scissor();
        ctrl.hit_clip = None;
    }
    description(ctrl, s, p, info, bank, dp, atlas, list);
}

fn spinner(list: &mut DrawList, time: f32, x: f32, y: f32, dp: f32, color: Rgba) {
    for i in 0..24 {
        let a = time * 6. + i as f32 * std::f32::consts::TAU / 24.;
        list.rect_rounded(
            Rect::new(
                x + (a.cos() * 9. - 1.5) * dp,
                y + (a.sin() * 9. - 1.5) * dp,
                3. * dp,
                3. * dp,
            ),
            1.5 * dp,
            2.,
            color.with_alpha(if i < 6 { 1. } else { 0.25 }),
        );
    }
}

fn modal_background(
    ctrl: &UiController,
    list: &mut DrawList,
    p: &ThemePalette,
    area: Rect,
    dp: f32,
) {
    if ctrl.state.skin == Skin::Liquid {
        list.glass(crate::ui_widgets::glass_spec(
            &ctrl.state,
            p,
            area,
            28. * dp,
            4.,
            1.,
            Rgba::TRANSPARENT,
            0.,
        ));
    } else {
        let radius = if ctrl.state.skin == Skin::Tml {
            6.
        } else if area.w <= 480. * dp {
            20.
        } else {
            24.
        };
        list.rect_bordered(area, radius * dp, 2., p.surface, p.outline, dp);
    }
}

fn import_menu(
    ctrl: &mut UiController,
    s: &SavesState,
    p: &ThemePalette,
    full: Rect,
    dp: f32,
    atlas: &mut TextureAtlas,
    list: &mut DrawList,
) {
    let source = s.group == -4;
    let labels = &s.labels;
    let width = (full.w - 24. * dp).min(640. * dp);
    let pad = if width < 346. * dp {
        12.
    } else if width < 500. * dp {
        24.
    } else {
        29.
    } * dp;
    let content_h = (if source { 154. } else { 238. }) * dp + pad * 2.;
    let height = content_h.min(full.h - 12. * dp);
    let window = Rect::new(
        (full.w - width) * 0.5,
        (full.h - height) * 0.5,
        width,
        height,
    );
    list.rect_rounded(full, 0., 2., Rgba::from_rgb_hex(0, 0.56));
    ctrl.push_hit(8300, full, "saves.close", true);
    ctrl.push_hit(8301, window, "", true);
    modal_background(ctrl, list, p, window, dp);
    let dy = ctrl.save_view.scroll(4, window, width, content_h).1;
    list.push_scissor(window);
    ctrl.hit_clip = Some(window);
    let x = window.x + pad;
    let y = window.y + pad - dy;
    let inner = width - 2. * pad;
    list.text(
        atlas,
        &labels[if source { 73 } else { 65 }],
        x,
        y + 6. * dp,
        21. * dp,
        true,
        inner - 44. * dp,
        1,
        0,
        p.on_surface,
    );
    let close = Rect::new(x + inner - 40. * dp, y, 40. * dp, 40. * dp);
    ctrl.push_hit(8302, close, "saves.close", true);
    list.icon(center_square(close, 16. * dp), icon_id::CLOSE, p.on_surface);
    list.text(
        atlas,
        &labels[if source { 74 } else { 66 }],
        x,
        y + 52. * dp,
        12. * dp,
        false,
        inner,
        1,
        0,
        p.on_surface_variant,
    );
    let actions: &[&str] = if source {
        &["saves.files", "saves.folder"]
    } else {
        &[
            "saves.otherImport:mod",
            "saves.otherImport:texture",
            "saves.otherImport:pack",
            "saves.source",
        ]
    };
    let col = (inner - 8. * dp) * 0.5;
    for (i, action) in actions.iter().enumerate() {
        let r = Rect::new(
            x + (i % 2) as f32 * (col + 8. * dp),
            y + (78. + 84. * (i / 2) as f32) * dp,
            col,
            76. * dp,
        );
        let base = if source { 75 } else { 67 } + i * 2;
        let press = ctrl.push_hit(8303 + i as u32, r, *action, true);
        list.rect_bordered(
            r,
            20. * dp,
            2.,
            p.primary.with_alpha(0.09 + press * 0.1),
            p.outline,
            dp,
        );
        let lead = (col * 0.22).min(39. * dp);
        list.icon(
            Rect::new(
                r.x + (lead - 20. * dp) * 0.5,
                r.y + 28. * dp,
                20. * dp,
                20. * dp,
            ),
            icon_id::FOLDER,
            p.primary,
        );
        list.text(
            atlas,
            &labels[base],
            r.x + lead,
            r.y + 13. * dp,
            13. * dp,
            true,
            col - lead - 5. * dp,
            1,
            0,
            p.on_surface,
        );
        list.text(
            atlas,
            &labels[base + 1],
            r.x + lead,
            r.y + 34. * dp,
            11. * dp,
            false,
            col - lead - 5. * dp,
            2,
            0,
            p.on_surface_variant,
        );
    }
    list.pop_scissor();
    ctrl.hit_clip = None;
}

#[allow(clippy::too_many_arguments)]
fn edit_dialog(
    ctrl: &mut UiController,
    s: &SavesState,
    item: &SaveItem,
    p: &ThemePalette,
    full: Rect,
    dp: f32,
    atlas: &mut TextureAtlas,
    list: &mut DrawList,
) {
    let l = &s.labels;
    let rename = s.group == -1;
    let pad = if full.w <= 480. * dp { 22. } else { 27. } * dp;
    let width = (full.w - 28. * dp).min(540. * dp);
    let inner = width - 2. * pad;
    let message = format!("{}  ·  {}\n\n{}", item.name, item.file, l[30]);
    let body_h = if rename {
        62. * dp
    } else {
        measure_text_multiline(atlas, &message, 14. * dp, false, inner, 12).1
    };
    let height = (body_h + 2. * pad + 92. * dp).min(full.h - 18. * dp);
    let modal = Rect::new(
        (full.w - width) * 0.5,
        (full.h - height) * 0.5,
        width,
        height,
    );
    list.rect_rounded(full, 0., 2., Rgba::from_rgb_hex(0, 0.56));
    ctrl.push_hit(8200, full, "saves.close", true);
    ctrl.push_hit(8201, modal, "", true);
    modal_background(ctrl, list, p, modal, dp);
    let r = modal.inset(pad, pad);
    let title_w = if rename { 0. } else { 42. * dp };
    if !rename {
        picture(
            list,
            atlas,
            Rect::new(r.x, r.y, 32. * dp, 32. * dp),
            s.art[5],
        );
    }
    list.text(
        atlas,
        &l[if rename { 7 } else { 29 }],
        r.x + title_w,
        r.y + 2. * dp,
        20. * dp,
        true,
        inner - title_w - 36. * dp,
        1,
        0,
        p.on_surface,
    );
    let x = Rect::new(r.right() - 34. * dp, r.y, 34. * dp, 34. * dp);
    ctrl.push_hit(8202, x, "saves.close", true);
    centered(list, atlas, x, "×", 24. * dp, false, p.on_surface);
    let body = Rect::new(r.x, r.y + 42. * dp, r.w, (r.h - 92. * dp).max(1.));
    if rename {
        let focused = ctrl.state.active_search_key == "saveName";
        let border = if focused {
            p.primary
        } else {
            p.on_surface_variant
        };
        let field = Rect::new(body.x, body.y + 6. * dp, body.w, (body.h - 6. * dp).max(1.));
        list.rect_bordered(
            field,
            4. * dp,
            2.,
            p.surface,
            border,
            if focused { 2. * dp } else { dp },
        );
        ctrl.push_hit(8203, field, "prompt:saveName", true);
        let lw = measure_text_w(atlas, &l[52], 12. * dp, false, inner - 30. * dp).0;
        let label = Rect::new(
            field.x + 12. * dp,
            field.y - 9. * dp,
            lw + 8. * dp,
            18. * dp,
        );
        list.rect_rounded(label, 0., 2., p.surface);
        centered(list, atlas, label, &l[52], 12. * dp, false, border);
        let tx = field.x + 16. * dp;
        let tw = list
            .text(
                atlas,
                &s.draft,
                tx,
                field.y + field.h * 0.5 - 10. * dp,
                16. * dp,
                false,
                inner - 32. * dp,
                1,
                0,
                p.on_surface,
            )
            .0;
        if focused {
            list.rect_rounded(
                Rect::new(
                    tx + tw,
                    field.y + field.h * 0.5 - 10. * dp,
                    1.5 * dp,
                    20. * dp,
                ),
                0.,
                2.,
                p.primary,
            );
        }
    } else {
        let dy = ctrl.save_view.scroll(3, body, body.w, body_h).1;
        list.push_scissor(body);
        list.text(
            atlas,
            &message,
            body.x,
            body.y - dy,
            14. * dp,
            false,
            body.w,
            12,
            0,
            p.on_surface,
        );
        list.pop_scissor();
    }
    let valid = s.editable
        && if rename {
            !s.draft.trim().is_empty()
                && s.draft.trim() != item.name
                && s.draft.encode_utf16().count() <= if s.is_player { 20 } else { 40 }
        } else {
            !item.favorite
        };
    let confirm = &l[if rename { 51 } else { 28 }];
    let bw = (measure_text_w(atlas, confirm, 14. * dp, true, inner * 0.55).0 + 40. * dp)
        .min(inner * 0.62);
    let ok = Rect::new(r.right() - bw, r.bottom() - 40. * dp, bw, 40. * dp);
    let cancel = Rect::new(r.x, ok.y, inner - bw - 10. * dp, ok.h);
    let cancel = Rect::new(
        cancel.right() - cancel.w.min(95. * dp),
        ok.y,
        cancel.w.min(95. * dp),
        ok.h,
    );
    ctrl.push_hit(8204, cancel, "saves.close", true);
    ctrl.push_hit(8205, ok, "saves.confirm", valid);
    centered(list, atlas, cancel, &l[50], 14. * dp, true, p.primary);
    list.rect_rounded(
        ok,
        20. * dp,
        2.,
        if !valid {
            p.outline
        } else if rename {
            p.primary
        } else {
            p.error
        },
    );
    centered(
        list,
        atlas,
        ok,
        confirm,
        14. * dp,
        true,
        if !valid {
            p.on_surface_variant
        } else if rename {
            p.on_primary
        } else {
            Rgba::WHITE
        },
    );
}

fn item_icon(list: &mut DrawList, atlas: &mut TextureAtlas, r: Rect, v: &StoredItem, color: Rgba) {
    if let Some(tex) = atlas.thumbs.get(&v.sprite) {
        if v.frames > 1 && tex.height % v.frames == 0 {
            let (w, h) = (tex.width as f32, (tex.height / v.frames) as f32);
            let scale = (r.w / w).min(r.h / h);
            let target = Rect::new(
                r.x + (r.w - w * scale) * 0.5,
                r.y + (r.h - h * scale) * 0.5,
                w * scale,
                h * scale,
            );
            list.sprite_frame(
                target,
                v.sprite,
                [0., 0., 1., 1. / v.frames as f32],
                Rgba::WHITE,
            );
        } else {
            picture(list, atlas, r, v.sprite);
        }
    } else {
        centered(
            list,
            atlas,
            r,
            &v.name.chars().take(1).collect::<String>(),
            r.h * 0.49,
            true,
            color,
        );
    }
}

#[allow(clippy::too_many_arguments)]
fn equipment_view(
    ctrl: &mut UiController,
    s: &SavesState,
    item: &SaveItem,
    p: &ThemePalette,
    left: Rect,
    narrow: bool,
    dp: f32,
    atlas: &mut TextureAtlas,
    list: &mut DrawList,
) {
    let l = &s.labels;
    let gap = if narrow { 8. } else { 10. } * dp;
    let pw = (left.w - gap) * if narrow { 0.4 } else { 0.82 / 1.97 };
    let portrait = Rect::new(left.x, left.y, pw, left.h);
    let rows = Rect::new(portrait.right() + gap, left.y, left.w - pw - gap, left.h);
    let shown = item.drawn_wing || atlas.has_thumb(item.wings[0].1);
    let hidden = s.contents.iter().any(|v| v.wing && v.hidden);
    let wings = s.contents.iter().any(|v| v.wing);
    let can_try = hidden || wings && !shown;
    let trial = ctrl.save_view.trial && atlas.has_thumb(item.wings[1].1);
    let status = if ctrl.save_view.trial && !trial {
        40
    } else if trial {
        41
    } else if shown {
        42
    } else if hidden {
        43
    } else if wings {
        44
    } else if !s.catalog && item.sprite == 0 {
        45
    } else {
        46
    };
    let ph = if narrow { 106. } else { 135. } * dp;
    let label_h = measure_text_multiline(atlas, &l[status], 11. * dp, false, pw, 4)
        .1
        .max(15. * dp);
    let height = 18. * dp
        + ph
        + label_h
        + if can_try { 65. * dp } else { 0. }
        + if s.partial { 18. * dp } else { 0. };
    let dy = ctrl.save_view.scroll(1, portrait, pw, height).1;
    list.push_scissor(portrait);
    ctrl.hit_clip = Some(portrait);
    let title = Rect::new(left.x, left.y - dy, pw, 18. * dp);
    centered(
        list,
        atlas,
        title,
        &l[if trial {
            38
        } else if item.sprite != 0 {
            39
        } else {
            16
        }],
        12. * dp,
        false,
        p.on_surface_variant,
    );
    let image = Rect::new(left.x, title.bottom(), pw, ph);
    player(list, atlas, item, image, trial, p.on_surface_variant);
    list.text(
        atlas,
        &l[status],
        left.x,
        image.bottom(),
        11. * dp,
        false,
        pw,
        4,
        1,
        if status == 40 {
            p.error
        } else {
            p.on_surface_variant
        },
    );
    let mut y = image.bottom() + label_h;
    if can_try {
        let button = Rect::new(left.x, y, pw, 46. * dp);
        ctrl.push_hit(8210, button, "saveview:trial", true);
        centered(
            list,
            atlas,
            button,
            &l[if trial { 36 } else { 35 }],
            12. * dp,
            true,
            p.primary,
        );
        y = button.bottom();
        if !trial {
            centered(
                list,
                atlas,
                Rect::new(left.x, y, pw, 18. * dp),
                &l[37],
                11. * dp,
                false,
                p.on_surface_variant,
            );
            y += 18. * dp;
        }
    }
    if item.partial {
        centered(
            list,
            atlas,
            Rect::new(left.x, y, pw, 18. * dp),
            &l[31],
            11. * dp,
            false,
            p.error,
        );
    }
    list.pop_scissor();
    ctrl.hit_clip = Some(rows);
    list.push_scissor(rows);
    if s.contents.is_empty() {
        list.text(
            atlas,
            &l[32],
            rows.x,
            rows.y,
            14. * dp,
            false,
            rows.w,
            3,
            0,
            p.on_surface_variant,
        );
    }
    let mut layout = std::mem::take(&mut ctrl.save_view.equipment);
    layout.measure(s, rows.w - 53. * dp, dp, ctrl.save_view.selected, atlas);
    let mut y = rows.y - ctrl.save_view.scroll(2, rows, rows.w, layout.total).1;
    for (i, (v, &(header, ref location, lh, rh))) in s.contents.iter().zip(&layout.rows).enumerate()
    {
        if header {
            list.text(
                atlas,
                &v.section,
                rows.x,
                y + 4. * dp,
                12. * dp,
                true,
                rows.w,
                1,
                0,
                p.primary,
            );
            y += 26. * dp;
        }
        let row = Rect::new(rows.x, y, rows.w, rh);
        y += rh + 4. * dp;
        if row.bottom() < rows.y || row.y > rows.bottom() {
            continue;
        }
        let active = ctrl.save_view.selected == i;
        ctrl.push_hit(8500 + i as u32, row, format!("saveview:{i}"), true);
        list.rect_rounded(
            row,
            8. * dp,
            2.,
            if active {
                p.selected
            } else {
                p.selected.with_alpha(0.45)
            },
        );
        item_icon(
            list,
            atlas,
            Rect::new(
                row.x + 7. * dp,
                row.y + rh * 0.5 - 16. * dp,
                32. * dp,
                32. * dp,
            ),
            v,
            p.primary,
        );
        list.text(
            atlas,
            location,
            row.x + 46. * dp,
            row.y + 5. * dp,
            11. * dp,
            false,
            row.w - 53. * dp,
            3,
            0,
            if v.hidden { p.error } else { p.primary },
        );
        list.text(
            atlas,
            &v.name,
            row.x + 46. * dp,
            row.y + 5. * dp + lh,
            13. * dp,
            active,
            row.w - 53. * dp,
            2,
            0,
            p.on_surface,
        );
    }
    ctrl.save_view.equipment = layout;
    list.pop_scissor();
    ctrl.hit_clip = None;
}
#[allow(clippy::too_many_arguments)]
fn description(
    ctrl: &mut UiController,
    s: &SavesState,
    p: &ThemePalette,
    info: Rect,
    bank: usize,
    dp: f32,
    atlas: &mut TextureAtlas,
    list: &mut DrawList,
) {
    let l = &s.labels;
    list.rect_rounded(info, 11. * dp, 2., p.primary.with_alpha(0.07));
    let r = info.inset(12. * dp, 12. * dp);
    let offset = ctrl
        .save_view
        .offsets
        .get(&3)
        .copied()
        .unwrap_or_default()
        .1;
    let start = r.y - offset;
    list.push_scissor(info);
    let mut y = start;
    macro_rules! line {
        ($text:expr,$size:expr,$bold:expr,$color:expr) => {{
            let h = list
                .text(atlas, $text, r.x, y, $size * dp, $bold, r.w, 32, 0, $color)
                .1;
            y += h.max($size * dp * 1.35) + 7. * dp;
        }};
    }
    macro_rules! rule {
        () => {{
            list.rect_rounded(Rect::new(r.x, y, r.w, dp), 0., 2., p.outline);
            y += 8. * dp;
        }};
    }
    line!(&l[19], 14., true, p.on_surface_variant);
    if let Some(v) = s.contents.get(ctrl.save_view.selected) {
        item_icon(
            list,
            atlas,
            Rect::new(r.x, y, 36. * dp, 36. * dp),
            v,
            p.primary,
        );
        let nh = list
            .text(
                atlas,
                &v.name,
                r.x + 43. * dp,
                y,
                15. * dp,
                true,
                r.w - 43. * dp,
                6,
                0,
                p.primary,
            )
            .1;
        y += nh.max(36. * dp) + 7. * dp;
        rule!();
        if s.group == 1 {
            line!(
                &format!("{}   {}", l[57], v.location),
                12.,
                false,
                p.on_surface
            );
        } else {
            line!(
                &format!("{}   {}", l[58], v.stack),
                12.,
                false,
                p.on_surface
            );
        }
        line!(
            &format!(
                "{}   {}",
                l[59],
                if v.source.is_empty() {
                    &l[62]
                } else {
                    &v.source
                }
            ),
            12.,
            false,
            p.on_surface
        );
        if !v.prefix.is_empty() {
            line!(
                &format!("{}   {}", l[60], v.prefix),
                12.,
                false,
                p.on_surface
            );
        }
        if v.item_id > 0 {
            line!(
                &format!("ID   {}", v.item_id),
                11.,
                false,
                p.on_surface_variant
            );
        }
        rule!();
        line!(&l[33], 12., true, p.on_surface_variant);
        if v.defense > 0 {
            line!(
                &format!("{}   {}", l[61], v.defense),
                13.,
                false,
                p.on_surface
            );
        }
        if !v.tip.is_empty() {
            for text in v.tip.lines() {
                line!(text, 13., false, p.on_surface);
            }
        } else if !v.pending && v.defense <= 0 {
            if s.group != 1 {
                let (label, n) = match (bank, v.slot) {
                    (0, 0..=9) => (56, v.slot + 1),
                    (0, 50..=53) => (21, v.slot - 49),
                    (0, 54..=57) => (22, v.slot - 53),
                    _ => (bank, v.slot + 1),
                };
                line!(&format!("{} · {}", l[label], n), 13., false, p.on_surface);
            }
            line!(&l[if v.wing { 63 } else { 55 }], 13., false, p.on_surface);
        }
        if !v.bonus.is_empty() {
            rule!();
            line!(&l[53], 13., true, p.primary);
            line!(&v.bonus, 13., false, p.on_surface);
        }
        if v.pending {
            line!(&l[54], 12., false, p.on_surface_variant);
        }
    } else {
        line!(&l[20], 14., false, p.on_surface);
    }
    list.pop_scissor();
    ctrl.save_view.scroll(3, info, info.w, y - start + 17. * dp);
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn storage_grid_preserves_hotbar_and_currency_slots() {
        assert_eq!(slot(0, 1, true, false), Some(5));
        assert_eq!(slot(0, 1, true, true), Some(1));
        assert_eq!(slot(0, 10, true, true), None);
        assert_eq!(slot(4, 10, true, false), Some(53));
        assert_eq!(slot(4, 11, true, false), Some(57));
        assert_eq!(slot(4, 7, false, false), Some(39));
    }

    fn fixture(player: bool) -> SavesState {
        SavesState {
            is_player: player,
            editable: true,
            inline_hint: true,
            labels: (0..79).map(|i| format!("label{i}")).collect(),
            items: vec![SaveItem {
                file: "sample".into(),
                name: "Example".into(),
                readable: true,
                can_rename: true,
                mp_or_seed: "1234".into(),
                hp_or_date: "100".into(),
                ..Default::default()
            }],
            ..Default::default()
        }
    }

    fn frame(ctrl: &mut UiController, s: &SavesState, w: f32, h: f32) {
        ctrl.hits.clear();
        ctrl.save_view.regions.clear();
        let mut list = DrawList::new();
        let mut atlas = TextureAtlas::new();
        let p = ThemePalette::for_skin(Skin::Tml, true);
        if s.expanded.is_empty() {
            cards(
                ctrl,
                &UiState::default(),
                s,
                &p,
                Rect::new(0., 0., w, h),
                1.,
                &mut atlas,
                &mut list,
            );
        } else {
            panel(ctrl, s, &p, w, h, 1., &mut atlas, &mut list);
        }
    }

    #[test]
    fn inventory_indices_preserve_first_matches_and_ignore_invalid_slots() {
        let items: Vec<_> = [57, 8, -1, 0, 8, 40, 58, i32::MAX]
            .into_iter()
            .map(|slot| StoredItem {
                slot,
                ..Default::default()
            })
            .collect();
        let indices = slot_indices(&items);
        for (slot, i) in indices.into_iter().enumerate() {
            let first = items.iter().position(|item| item.slot == slot as i32);
            assert_eq!(items.get(i).map(|_| i), first);
        }
    }

    #[test]
    fn damaged_favorites_keep_details_accessible_and_edits_disabled() {
        for player in [true, false] {
            let mut ctrl = UiController::new();
            let mut s = fixture(player);
            s.editable = false;
            s.status = "Read only".into();
            frame(&mut ctrl, &s, 820., 440.);
            assert!(ctrl
                .hits
                .iter()
                .any(|h| h.enabled && h.action.starts_with("saves.open:")));
            for action in ["favorite", "delete", "rename"] {
                let name = format!("saves.{action}:sample");
                assert!(!ctrl.hits.iter().any(|h| h.enabled && h.action == name));
            }
        }
    }

    #[test]
    fn wrapped_hint_and_selection_follow_card_type_and_visibility() {
        for (player, snapshot, inline, width, wrapped) in [
            (false, false, false, 420., false),
            (true, true, false, 420., false),
            (true, false, true, 820., false),
            (true, false, false, 820., true),
            (true, false, true, 420., true),
        ] {
            let mut s = fixture(player);
            s.inline_hint = inline;
            s.items[0].selected = true;
            s.items[0].snapshot = snapshot;
            s.items = vec![s.items[0].clone(); 20];
            let mut ctrl = UiController::new();
            let mut atlas = TextureAtlas::new();
            let theme = ThemePalette::for_skin(Skin::Tml, true);
            let draw = |ctrl: &mut UiController, atlas: &mut TextureAtlas| {
                cards(
                    ctrl,
                    &UiState::default(),
                    &s,
                    &theme,
                    Rect::new(0., 0., width, 420.),
                    1.,
                    atlas,
                    &mut DrawList::new(),
                )
            };
            let height = draw(&mut ctrl, &mut atlas);
            let mut text = Vec::new();
            while let Some(request) = atlas.pop_pending_request() {
                text.push(request.text);
            }
            assert_eq!(text.iter().any(|t| t == "label16  ·  label17"), wrapped);
            assert_eq!(text.iter().any(|t| t == "✓ Example"), !player);
            ctrl.scroll_y = height - 420.;
            assert_eq!(height, draw(&mut ctrl, &mut atlas));
        }
    }

    #[test]
    fn equipment_waits_for_real_heights_and_invalidates_when_layout_changes() {
        let mut ctrl = UiController::new();
        let mut s = fixture(true);
        s.group = 1;
        s.expanded = "sample".into();
        s.contents.push(StoredItem {
            name: "Armor".into(),
            location: "Slot".into(),
            wing: true,
            hidden: true,
            ..Default::default()
        });
        let mut atlas = TextureAtlas::new();
        let layout = &mut ctrl.save_view.equipment;
        layout.measure(&s, 128., 1., 0, &mut atlas);
        assert!(layout.key.is_none());
        assert_eq!(layout.rows[0].1, "Slot · label63 · label64");
        while let Some(req) = atlas.pop_pending_request() {
            unsafe { atlas.upload_text_glyph(req.key, 50, 48, &[]) };
        }
        layout.measure(&s, 128., 1., 0, &mut atlas);
        assert_eq!(layout.total, 136.);
        assert!(layout.key.is_some());
        for (width, dp, selected) in [(128., 1., 1), (90., 1., 0), (128., 2., 0)] {
            layout.measure(&s, width, dp, selected, &mut atlas);
            assert!(layout.key.is_none());
            layout.measure(&s, 128., 1., 0, &mut atlas);
            assert!(layout.key.is_some());
        }
        let next = UiState {
            library: LibraryPayload::Saves(s.clone()),
            ..Default::default()
        };
        ctrl.apply_state(next.clone());
        ctrl.save_view
            .equipment
            .measure(&s, 128., 1., 0, &mut atlas);
        assert!(ctrl.save_view.equipment.key.is_some());
        ctrl.apply_state(next);
        assert!(ctrl.save_view.equipment.key.is_none());
    }

    #[test]
    fn leaving_a_dialog_preserves_the_card_strip_only() {
        let mut view = View::default();
        view.offsets.insert(100000, (81., 0.));
        view.offsets.insert(3, (0., 72.));
        view.trial = true;
        view.reset_panel();
        assert_eq!(view.offsets.get(&100000), Some(&(81., 0.)));
        assert_eq!(view.offsets.get(&3), None);
        assert!(!view.trial);
    }

    #[test]
    fn import_is_available_even_when_the_library_is_empty() {
        let mut ctrl = UiController::new();
        let mut s = fixture(false);
        s.items.clear();
        s.expanded = "@import".into();
        for (group, expected) in [(-3, "saves.source"), (-4, "saves.folder")] {
            s.group = group;
            frame(&mut ctrl, &s, 320., 480.);
            assert!(ctrl.hits.iter().any(|h| h.action == expected));
        }
    }

    #[test]
    fn wing_frames_match_both_rebirth_sheets_and_vanilla() {
        assert_eq!(wing_rows(-9, 86, 248), 4);
        assert_eq!(wing_rows(-9, 86, 558), 9);
        assert_eq!(wing_rows(40, 62, 700), 14);
        assert_eq!(wing_rows(-4, 64, 64), 1);
    }

    #[test]
    fn compact_action_strip_scrolls_without_selecting_or_deleting() {
        let mut ctrl = UiController::new();
        let s = fixture(true);
        ctrl.state.library = LibraryPayload::Saves(s.clone());
        frame(&mut ctrl, &s, 320., 600.);
        assert!(!ctrl.hits.iter().any(|h| h.action == "saves.delete:sample"));
        let y = ctrl.save_view.regions[0].rect.y + 20.;
        ctrl.on_touch(0, 260., y, 1.);
        ctrl.on_touch(2, 40., y, 1.);
        ctrl.on_touch(1, 40., y, 1.);
        frame(&mut ctrl, &s, 320., 600.);
        assert!(ctrl
            .hits
            .iter()
            .any(|h| h.action == "saves.delete:sample" && h.rect.right() <= 311.));
        assert!(ctrl.actions.is_empty());
        assert_eq!(ctrl.scroll_y, 0.);
    }

    #[test]
    fn loaded_cards_remain_visible_but_inactive_during_artwork_loading() {
        for player in [true, false] {
            let mut ctrl = UiController::new();
            let mut s = fixture(player);
            s.loading = true;
            s.editable = false;
            s.status = "Loading".into();
            s.items[0].favorite = true;
            frame(&mut ctrl, &s, 820., 400.);
            assert!(ctrl.hits.iter().any(|h| h.action == "saves.select:sample"));
            assert!(ctrl.hits.iter().all(|h| !h.enabled));
            s.items.clear();
            frame(&mut ctrl, &s, 820., 400.);
            assert!(ctrl.hits.is_empty());
        }
    }

    #[test]
    fn wide_and_compact_rows_keep_the_original_bank_order_and_world_actions() {
        for width in [480., 642., 643., 820.] {
            for player in [true, false] {
                let mut ctrl = UiController::new();
                let s = fixture(player);
                frame(&mut ctrl, &s, width, 400.);
                let actions: Vec<_> = ctrl
                    .hits
                    .iter()
                    .filter(|h| h.enabled)
                    .map(|h| h.action.as_str())
                    .collect();
                if player {
                    assert_eq!(
                        &actions[1..7],
                        &[
                            "saves.open:1:sample",
                            "saves.open:0:sample",
                            "saves.open:5:sample",
                            "saves.open:6:sample",
                            "saves.open:8:sample",
                            "saves.open:7:sample"
                        ]
                    );
                } else {
                    assert_eq!(
                        &actions[1..3],
                        &["saves.copy:sample", "saves.open:0:sample"]
                    );
                }
                assert_eq!(
                    &actions[actions.len() - 3..],
                    &[
                        "saves.favorite:sample",
                        "saves.rename:sample",
                        "saves.delete:sample"
                    ]
                );
                let row = ctrl.hits[0].rect;
                let last = ctrl.hits.last().unwrap().rect;
                assert_eq!(last.y > row.y + row.h * 0.5, width < 643.);
            }
        }
    }

    #[test]
    fn confirmation_checks_name_and_favorite_and_never_edits_on_open() {
        for player in [false, true] {
            let mut ctrl = UiController::new();
            let mut s = fixture(player);
            s.group = -1;
            s.expanded = "sample".into();
            let max = if player { 20 } else { 40 };
            for (draft, valid) in [
                ("   ".into(), false),
                (" Example ".into(), false),
                ("a".repeat(max), true),
                ("a".repeat(max + 1), false),
            ] {
                s.draft = draft;
                frame(&mut ctrl, &s, 360., 640.);
                assert_eq!(
                    ctrl.hits
                        .iter()
                        .find(|h| h.action == "saves.confirm")
                        .unwrap()
                        .enabled,
                    valid
                );
            }
            s.group = -2;
            s.items[0].favorite = true;
            frame(&mut ctrl, &s, 800., 360.);
            assert!(!ctrl
                .hits
                .iter()
                .any(|h| h.action == "saves.confirm" && h.enabled));
            assert!(ctrl.actions.is_empty());
        }
    }

    #[test]
    fn detail_and_equipment_scroll_independently_in_both_orientations() {
        for (w, h) in [(360., 720.), (760., 340.)] {
            let mut ctrl = UiController::new();
            let mut s = fixture(true);
            s.expanded = "sample".into();
            s.group = 1;
            s.contents = (0..30)
                .map(|i| StoredItem {
                    slot: i,
                    name: "Armor".into(),
                    section: "Armor".into(),
                    hidden: true,
                    wing: true,
                    tip: "Multiline tip\n".repeat(40),
                    ..Default::default()
                })
                .collect();
            frame(&mut ctrl, &s, w, h);
            assert!(ctrl.hits.iter().any(|h| h.action == "saveview:trial"));
            for id in [2, 3] {
                let rect = ctrl
                    .save_view
                    .regions
                    .iter()
                    .find(|a| a.id == id)
                    .unwrap()
                    .rect;
                let x = rect.x + 5.;
                assert!(!ctrl.save_view.touch(0, x, rect.y + 50., 1.));
                assert!(ctrl.save_view.touch(2, x, rect.y + 25., 1.));
                assert!(ctrl.save_view.touch(1, x, rect.y + 25., 1.));
                assert_eq!(ctrl.save_view.offsets[&id].1, 25.);
            }
            ctrl.save_view.command("4");
            assert_eq!(ctrl.save_view.offsets[&2].1, 25.);
            assert!(!ctrl.save_view.offsets.contains_key(&3));
        }
    }

    #[test]
    fn map_matches_camera_limits_and_releases_partial_edge_tiles() {
        let mut atlas = TextureAtlas::new();
        let path = std::env::temp_dir().join(format!("tml-map-{}.rgba", std::process::id()));
        std::fs::write(&path, vec![0; 513 * 515 * 4]).unwrap();
        assert!(atlas.set_map(path.to_str().unwrap(), (513, 515)));
        std::fs::remove_file(path).unwrap();
        let corner = atlas.thumbs[&(MAP_TEXTURE + 3)];
        assert_eq!((corner.width, corner.height), (1, 3));
        atlas.set_map("", (0, 0));
        assert!(!atlas.has_thumb(MAP_TEXTURE));
        let mut view = View {
            map: Rect::new(0., 0., 640., 360.),
            spawn: (12., -3.),
            ..Default::default()
        };
        view.command("spawn");
        assert_eq!((view.zoom, view.shift), (16., (192., -48.)));
        view.command("all");
        view.scale(2., 400., 130.);
        assert_eq!(view.shift, (-80., 50.));
        view.scale(100., 320., 180.);
        assert_eq!(view.zoom, 128.);
        view.command("all");
        assert_eq!((view.zoom, view.shift), (1., (0., 0.)));
    }
}
