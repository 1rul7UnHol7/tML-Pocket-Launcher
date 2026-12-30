use super::*;

#[test]
fn gog_decodes_both_phases_and_rejects_incomplete_payloads() {
    fn string(buf: &mut Vec<u8>, value: &str) {
        buf.extend_from_slice(&(value.len() as u32).to_le_bytes());
        buf.extend_from_slice(value.as_bytes());
    }
    for ready in [false, true] {
        let mut buf = vec![9];
        buf.extend_from_slice(&[0; 8 + 4 + 9 * 4]);
        buf.extend_from_slice(&[24, 0]);
        string(&mut buf, "GOG");
        buf.extend_from_slice(&[1, 1, 0]);
        for _ in 0..6 {
            string(&mut buf, "");
        }
        buf.extend_from_slice(&[0; 11]);
        buf.extend_from_slice(&900i32.to_le_bytes());
        buf.extend_from_slice(&[ready as u8, 0, 0]);
        string(&mut buf, "");
        if ready {
            string(&mut buf, "account");
            string(&mut buf, "connected");
            buf.push(1);
            for _ in 0..5 {
                string(&mut buf, "label");
            }
            buf.extend_from_slice(&1u32.to_le_bytes());
            string(&mut buf, "123");
            string(&mut buf, "1.4");
            buf.push(1);
        } else {
            string(&mut buf, "");
            for _ in 0..6 {
                string(&mut buf, "label");
            }
        }
        let LibraryPayload::Gog(s) = UiState::decode(&buf).unwrap().library else {
            panic!()
        };
        assert_eq!(s.ready, ready);
        if ready {
            assert_eq!(s.installers[0].action, "gog.selectInstaller:123");
        } else {
            assert_eq!(s.labels[1], "label GOG");
        }
        buf.pop();
        assert!(UiState::decode(&buf).is_none());
    }
}

#[test]
fn rejects_retired_steam_screen_id() {
    let mut buf = vec![9];
    buf.extend_from_slice(&[0; 8 + 4 + 9 * 4]);
    buf.extend_from_slice(&[23, 0]);
    buf.extend_from_slice(&[0; 128]);
    assert!(UiState::decode(&buf).is_none());
}

#[test]
fn save_pages_decode_favorites_layers_and_item_details() {
    fn string(buf: &mut Vec<u8>, value: &str) {
        buf.extend_from_slice(&(value.len() as u32).to_le_bytes());
        buf.extend_from_slice(value.as_bytes());
    }
    for page in [8, 9] {
        let mut buf = vec![9];
        buf.extend_from_slice(&[0; 8 + 4 + 9 * 4]);
        buf.extend_from_slice(&[page, 0]);
        string(&mut buf, "Library");
        buf.extend_from_slice(&[1, 1, 0]);
        for _ in 0..6 {
            string(&mut buf, "");
        }
        buf.extend_from_slice(&[0; 11]);
        buf.extend_from_slice(&[(page == 8) as u8, 1]);
        string(&mut buf, "");
        buf.push(0);
        buf.extend_from_slice(&[0, 1]);
        string(&mut buf, "draft");
        buf.extend_from_slice(&79u32.to_le_bytes());
        for _ in 0..79 {
            string(&mut buf, "");
        }
        buf.extend_from_slice(&[0; 13 * 8]);
        string(&mut buf, "example");
        string(&mut buf, "map.rgba");
        buf.extend_from_slice(&[0; 4 * 4 + 4 + 4]);
        buf.extend_from_slice(&1u32.to_le_bytes());
        buf.extend_from_slice(&0i32.to_le_bytes());
        buf.extend_from_slice(&42u64.to_le_bytes());
        buf.extend_from_slice(&[0; 5]);
        for text in ["Item", "Armor", "Slot", "Tip", "Source", "Prefix", "Bonus"] {
            string(&mut buf, text);
        }
        buf.extend_from_slice(&[0; 15]);
        buf.extend_from_slice(&1u32.to_le_bytes());
        for text in ["example", "Name"] {
            string(&mut buf, text);
        }
        buf.extend_from_slice(&[0, 1, 1]);
        buf.extend_from_slice(&[0; 30]);
        for _ in 0..5 {
            string(&mut buf, "");
        }
        buf.extend_from_slice(&[0; 27 * 8 + 7 * 4]);
        let state = UiState::decode(&buf).expect("save page");
        let LibraryPayload::Saves(saves) = state.library else {
            panic!("expected saves")
        };
        assert_eq!(saves.is_player, page == 8);
        assert!(saves.items[0].favorite && saves.items[0].readable);
        assert_eq!(saves.contents[0].sprite, 42);
        assert_eq!(saves.map_path, "map.rgba");
        assert_eq!(saves.contents[0].section, "Armor");
        assert_eq!(saves.draft, "draft");
        buf.pop();
        assert!(UiState::decode(&buf).is_none());
    }
}

#[test]
fn versions_keep_the_font_key_and_each_download_status() {
    fn string(buf: &mut Vec<u8>, value: &str) {
        buf.extend_from_slice(&(value.len() as u32).to_le_bytes());
        buf.extend_from_slice(value.as_bytes());
    }
    let mut buf = vec![9];
    buf.extend_from_slice(&1234u64.to_le_bytes());
    buf.extend_from_slice(&[1, 1, 1, 1]); // Terraria, dark, motion, clear
    buf.extend_from_slice(&[0; 9 * 4]); // appearance parameters and four colors
    buf.extend_from_slice(&[3, 0]); // versions, no modal
    string(&mut buf, "tModLoader");
    buf.extend_from_slice(&[1, 1, 0]); // back, rail, tabs
    for _ in 0..6 {
        string(&mut buf, "");
    }
    buf.extend_from_slice(&[0; 11]); // runtime flags, two versions and progress
    for text in ["Versions", "Two releases", ""] {
        string(&mut buf, text);
    }
    buf.extend_from_slice(&[0; 7]);
    for _ in 0..16 {
        string(&mut buf, "");
    }
    buf.push(0);
    buf.extend_from_slice(&2u32.to_le_bytes());
    for (id, status, percent) in [("one", "45%", 45_i32), ("two", "", -1_i32)] {
        for text in [id, "v1", "release", "", ""] {
            string(&mut buf, text);
        }
        buf.extend_from_slice(&[0, 0]);
        string(&mut buf, "install");
        string(&mut buf, status);
        buf.extend_from_slice(&percent.to_le_bytes());
    }
    let state = UiState::decode(&buf).expect("valid catalog");
    assert_eq!(state.font_key, 1234);
    assert_eq!(state.skin, Skin::Tml);
    assert!(state.dark);
    let LibraryPayload::Catalog(cat) = state.library else {
        panic!("expected versions")
    };
    assert_eq!(cat.items[0].task_percent, 45);
    assert_eq!(cat.items[0].task_status, "45%");
    assert_eq!(cat.items[1].id, "two");
    assert!(cat.items[1].task_status.is_empty());
    assert_eq!(cat.items[1].task_percent, -1);
    buf.pop();
    assert!(UiState::decode(&buf).is_none());
}

#[test]
fn kotlin_download_snapshot_preserves_fields_and_rejects_truncation() {
    let mut bytes: Vec<u8> =
        include_str!("../../../../../../app/src/test/resources/protocol/download-v8.hex")
            .split_whitespace()
            .map(|v| u8::from_str_radix(v, 16).unwrap())
            .collect();
    let state = UiState::decode(&bytes).unwrap();
    assert_eq!(state.font_key, 0x0102030405060708);
    assert_eq!(state.flow_colors, [0x123456, 0, 0, 0]);
    let labels = include_str!("fixtures/zh-CN.txt")
        .lines()
        .collect::<Vec<_>>();
    assert_eq!(state.page_title, labels[0]);
    assert_eq!(state.download_major, 11);
    assert_eq!(state.download_progress, -1);
    assert_eq!(state.s_dl_status, "Прогресс");
    assert_eq!(state.s_dl_subtitle, ".NET 11");
    assert_eq!(state.s_dl_cancel, labels[1]);
    for end in 0..bytes.len() {
        assert!(UiState::decode(&bytes[..end]).is_none());
    }
    bytes[0] = 255;
    assert!(UiState::decode(&bytes).is_none());
}

#[test]
fn controls_v9_round_trips_and_sanitizes_non_finite_floats() {
    fn string(buf: &mut Vec<u8>, value: &str) {
        buf.extend_from_slice(&(value.len() as u32).to_le_bytes());
        buf.extend_from_slice(value.as_bytes());
    }
    let mut buf = vec![9];
    buf.extend_from_slice(&[0; 8 + 4 + 9 * 4]);
    buf.extend_from_slice(&[15, 0]); // ScreenMode::Controls, no modal
    string(&mut buf, "Controls");
    buf.extend_from_slice(&[1, 1, 0]);
    for _ in 0..6 {
        string(&mut buf, "");
    }
    buf.extend_from_slice(&[0; 11]);
    // ControlsState payload
    buf.extend_from_slice(&[0, 0]); // busy, loading
    string(&mut buf, ""); // error
    string(&mut buf, ""); // unavailable
    buf.extend_from_slice(&[0, 1]); // can_delete, show_bg
    buf.extend_from_slice(&0u64.to_le_bytes()); // bg_thumb_id
    for s in [
        "ral-id",
        "ral-id",
        "RAL layout",
        "tML · 1.0",
        "Notes",
        "Choose",
        "New",
        "Import",
        "Apply",
        "Applied",
        "Export",
        "Copy",
        "Delete",
        "More",
        "Preview bg",
        "Desc",
        "Loading",
        "Empty",
        "Refresh",
        "Apply?",
        "Delete?",
    ] {
        string(&mut buf, s);
    }
    buf.push(1); // control_mode = Ral
    for s in ["Control Mode", "Mobile", "RAL", "PC", "No controls in PC"] {
        string(&mut buf, s);
    }
    buf.extend_from_slice(&1u32.to_le_bytes()); // 1 pack
    string(&mut buf, "ral-id");
    string(&mut buf, "RAL layout");
    buf.extend_from_slice(&[1, 1, 0]);
    buf.extend_from_slice(&1u32.to_le_bytes()); // 1 node with NaN coordinates
    for v in [f32::NAN, 0.5, f32::INFINITY, 0.2] {
        buf.extend_from_slice(&v.to_le_bytes());
    }
    buf.extend_from_slice(&[0, 0]); // kind, is_rect
    string(&mut buf, "Move");
    buf.extend_from_slice(&0u32.to_le_bytes());
    buf.extend_from_slice(&0u32.to_le_bytes());
    buf.extend_from_slice(&f32::NAN.to_le_bytes());
    buf.extend_from_slice(&f32::NEG_INFINITY.to_le_bytes());
    buf.extend_from_slice(&0u64.to_le_bytes());

    let state = UiState::decode(&buf).expect("valid v9 controls");
    let LibraryPayload::Controls(co) = state.library else {
        panic!("expected controls");
    };
    assert_eq!(co.control_mode, 1);
    assert_eq!(co.s_mode_label, "Control Mode");
    assert_eq!(co.s_mode_ral, "RAL");
    assert_eq!(co.s_pc_canvas_hint, "No controls in PC");
    assert_eq!(co.nodes[0].x, 0.0);
    assert_eq!(co.nodes[0].w, 0.0);
    assert_eq!(co.nodes[0].opacity, 0.0);
    assert_eq!(co.nodes[0].knob_ratio, 0.0);
    buf[0] = 8;
    assert!(UiState::decode(&buf).is_none());
}
