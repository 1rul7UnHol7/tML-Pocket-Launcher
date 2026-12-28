"""Check packaged touch artwork and the JNI export used during GameActivity startup."""
import base64
import io
import json
import re
import struct
import sys
import tarfile
import zipfile


def exports(data, symbol):
    if data[:6] != b'\x7fELF\x02\x01':
        raise ValueError('Expected a little-endian ELF64 shared library')
    offset, = struct.unpack_from('<Q', data, 40)
    stride, count = struct.unpack_from('<HH', data, 58)
    sections = [struct.unpack_from('<IIQQQQIIQQ', data, offset + i * stride) for i in range(count)]
    for section in sections:
        if section[1] != 11:  # SHT_DYNSYM
            continue
        strings = sections[section[6]]
        names = data[strings[4]:strings[4] + strings[5]]
        for pos in range(section[4], section[4] + section[5], section[9]):
            name, info, visibility, index = struct.unpack_from('<IBBH', data, pos)
            if index and info >> 4 in (1, 2) and visibility & 3 in (0, 3) and names.startswith(symbol + b'\0', name):
                return True
    return False


def valid_operation(op):
    if len(op) != 5:
        return False
    if op[0] == 'svgPath':
        return isinstance(op[1], str) and bool(op[1])
    if op[0] != 'pixels':
        return False
    # TouchDrawings.draw reads a byte per pixel and an Android colour palette.
    _, w, h, palette, data = op
    if not (isinstance(w, int) and isinstance(h, int) and w > 0 and h > 0
            and 1 <= len(palette) <= 256 and all(re.fullmatch(r'#[0-9a-fA-F]{6}(?:[0-9a-fA-F]{2})?', c) for c in palette)):
        return False
    indices = base64.b64decode(data, validate=True)
    return len(indices) == w * h and max(indices) < len(palette)


def check(path):
    with zipfile.ZipFile(path) as apk:
        # Reject a stale managed payload even when the APK has the current preview resource.
        layout = apk.read('control-layout.json')
        if not json.loads(layout).get('advanced', {}).get('buttons'):
            raise ValueError('Missing automatic control slots')
        with tarfile.open(fileobj=io.BytesIO(apk.read('assets/launcher/payload.tar.xz')), mode='r:xz') as payload:
            gameplay = payload.extractfile('MobileLauncher.Gameplay.dll').read()
            if layout not in gameplay:
                raise ValueError('Android preview and gameplay embed different control layouts')
        bridge = b'Java_app_com_tmlpocket_core_platform_NativeCoreClr_nativeRegisterBridgeActivity'
        if not exports(apk.read('lib/arm64-v8a/libmain.so'), bridge):
            raise ValueError('Rebuild libmain.so: missing activity registration JNI export')
        converter = b'Java_app_com_tmlpocket_feature_installation_MobileTerrariaConverter_convertNative'
        if not exports(apk.read('lib/arm64-v8a/libterraria_converter.so'), converter):
            raise ValueError('Missing PE converter JNI export')
        drawings = json.loads(apk.read('assets/launcher/touch-drawings.json'))
        if not drawings.get('MobileControls/JoystickPad'):
            raise ValueError('Default joystick drawing is missing')
        sprites = json.loads(apk.read('assets/mobile-controls/control-sprites.json'))['assets']
        extras = json.loads(apk.read('assets/mobile-controls/pe-extras.json'))
        aliases = json.loads(apk.read('assets/mobile-controls/asset-aliases.json'))
        if not set(aliases.values()) <= sprites.keys() or 'MobileMenu/Missing' not in extras:
            raise ValueError('Invalid PE sprite alias or missing PE placeholder')
        pe = sprites.keys() | extras.keys() | aliases.keys()
        # MobileControlArtPreview and RadialArtwork explicitly use these layers only
        # with drawn textures. PE uses its native composite icons and radial menu.
        drawn_only = {'ControlInsets/QuickPotions', 'ControlInsets/ZoomPair', 'Radial/Dial', 'Radial/Hub',
                      'Radial/Divider'} | {f'Radial/Focus{i}' for i in range(4, 13)}
        if not drawn_only <= drawings.keys():
            raise ValueError(f'Missing drawn control layers: {sorted(drawn_only - drawings.keys())}')
        for button, glyph in (('BackpackIcon', 'PhoneInventoryGlyph'), ('Settings', 'PhoneMenuGlyph')):
            if drawings['MobileControls/' + button] != drawings['MobileControls/' + glyph]:
                raise ValueError(f'PC hotbar icon must not include a button frame: {button}')
        for name in ('Radial/Dial', 'Radial/Hub'):
            op = drawings[name][2][0]
            if op[0] != 'pixels' or not valid_operation(op):
                raise ValueError(f'Invalid PC wheel layer: {name}')
            _, width, height, palette, data = op
            pixels = base64.b64decode(data)
            center = (height // 2) * width + width // 2
            # The plain translucent center stays clear of gems and direction markers.
            color = palette[pixels[center]]
            if len(color) != 9 or not 0 < int(color[1:3], 16) < 255 or len(set(pixels[center-2:center+2])) != 1:
                raise ValueError(f'Expected a plain translucent PC wheel center: {name}')
        # PC-only menu variants share a base asset with a gameplay control.
        # Both the base asset and the PE equivalent must remain available.
        for name, recipe in drawings.items():
            if name.startswith('MenuIcons/'):
                base = name[len('MenuIcons/'):]
                if base not in drawings or base not in pe or drawings[base] == recipe:
                    raise ValueError(f'Invalid menu variant for {base}')
        missing = {name.replace('MenuChrome/', 'MobileMenu/') for name in drawings
                   if not name.startswith('MenuIcons/')} - pe - drawn_only
        if missing:
            raise ValueError(f'No PE mapping for {sorted(missing)}')
        controls = json.loads(apk.read('assets/mobile-controls/control-textures.json'))['textures']
        for entry in controls.values():
            name = entry['file'].rsplit('.', 1)[0]
            if name not in pe or name not in drawings:
                raise ValueError(f'Control sprite unavailable in one interface: {name}')
        for name, (_, _, operations) in list(drawings.items()) + list(extras.items()):
            if not operations or not all(valid_operation(op) for op in operations):
                raise ValueError(f'Incompatible interface drawing recipe {name}')


if __name__ == '__main__':
    check(sys.argv[1])
