"""Check packaged touch artwork and the JNI export used during GameActivity startup."""
import base64
import binascii
import json
import re
import struct
import sys
import zipfile


def exports(data, symbol):
    if data[:6] == b'\x7fELF\x02\x01':
        offset, = struct.unpack_from('<Q', data, 40)
        stride, count = struct.unpack_from('<HH', data, 58)
        sections = [struct.unpack_from('<IIQQQQIIQQ', data, offset + i * stride) for i in range(count)]
        is_elf32 = False
    elif data[:6] == b'\x7fELF\x01\x01':
        offset, = struct.unpack_from('<I', data, 32)
        stride, count = struct.unpack_from('<HH', data, 46)
        sections = [struct.unpack_from('<IIIIIIIIII', data, offset + i * stride) for i in range(count)]
        is_elf32 = True
    else:
        raise ValueError('Expected little-endian ELF32/ELF64 libmain.so')
    for section in sections:
        if section[1] != 11:  # SHT_DYNSYM
            continue
        strings = sections[section[6]]
        names = data[strings[4]:strings[4] + strings[5]]
        for pos in range(section[4], section[4] + section[5], section[9]):
            if is_elf32:
                name, _, _, info, visibility, index = struct.unpack_from('<IIIBBH', data, pos)
            else:
                name, info, visibility, index = struct.unpack_from('<IBBH', data, pos)
            if index and info >> 4 in (1, 2) and visibility & 3 in (0, 3) and names.startswith(symbol + b'\0', name):
                return True
    return False


def check(path):
    with zipfile.ZipFile(path) as apk:
        bridge = b'Java_app_com_tmlpocket_core_platform_NativeCoreClr_nativeRegisterBridgeActivity'
        libmain = 'lib/arm64-v8a/libmain.so' if 'lib/arm64-v8a/libmain.so' in apk.namelist() else 'lib/armeabi-v7a/libmain.so'
        if not exports(apk.read(libmain), bridge):
            raise ValueError('Rebuild libmain.so: missing activity registration JNI export')
        drawings = json.loads(apk.read('assets/launcher/touch-drawings.json'))
        if not drawings.get('MobileControls/JoystickPad'):
            raise ValueError('Default joystick drawing is missing')
        sprites = json.loads(apk.read('assets/mobile-controls/control-sprites.json'))['assets']
        extras = json.loads(apk.read('assets/mobile-controls/pe-extras.json'))
        aliases = json.loads(apk.read('assets/mobile-controls/asset-aliases.json'))
        if not set(aliases.values()) <= sprites.keys() or 'MobileMenu/Missing' not in extras:
            raise ValueError('Invalid PE sprite alias or missing PE placeholder')
        pe = sprites.keys() | extras.keys() | aliases.keys()
        # MobileControlArtPreview and RadialArtwork use these only for drawn themes.
        themed = json.loads(apk.read('assets/launcher/calamity-drawings.json'))
        drawn_only = {'ControlInsets/ZoomPair', 'ControlInsets/QuickPotions', 'Radial/Dial',
                      'Radial/Hub', 'Radial/Divider'} | {f'Radial/Focus{n}' for n in range(4, 13)}
        if not drawn_only <= drawings.keys() & themed.keys():
            raise ValueError('Incomplete radial or inset artwork in a drawn theme')
        missing = {name.replace('MenuChrome/', 'MobileMenu/') for name in drawings} - drawn_only - pe
        if missing:
            raise ValueError(f'No PE mapping for {sorted(missing)}')
        controls = json.loads(apk.read('assets/mobile-controls/control-textures.json'))['textures']
        for entry in controls.values():
            name = entry['file'].rsplit('.', 1)[0]
            if name not in pe or name not in drawings:
                raise ValueError(f'Control sprite unavailable in one interface: {name}')

        def valid_operation(op):
            if not isinstance(op, list) or len(op) != 5:
                return False
            if op[0] == 'svgPath':
                return isinstance(op[1], str)
            if op[0] == 'pixels':
                width, height, palette, data = op[1:]
                if not (type(width) is int and width > 0 and type(height) is int and height > 0 and
                        isinstance(palette, list) and 0 < len(palette) <= 256 and
                        all(isinstance(c, str) and re.fullmatch(r'#[0-9a-fA-F]{6}([0-9a-fA-F]{2})?', c)
                            for c in palette) and isinstance(data, str)):
                    return False
                try:
                    indices = base64.b64decode(data, validate=True)
                except (ValueError, binascii.Error):
                    return False
                return len(indices) == width * height and max(indices) < len(palette)
            return False

        for name, (_, _, operations) in list(drawings.items()) + list(themed.items()) + list(extras.items()):
            if not operations or any(not valid_operation(op) for op in operations):
                raise ValueError(f'Incompatible interface drawing recipe {name}')


if __name__ == '__main__':
    check(sys.argv[1])
