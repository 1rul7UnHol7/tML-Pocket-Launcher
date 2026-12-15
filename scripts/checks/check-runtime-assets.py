"""Check packaged touch artwork and the JNI export used during GameActivity startup."""
import json
import struct
import sys
import zipfile


def exports(data, symbol):
    if data[:6] != b'\x7fELF\x02\x01':
        raise ValueError('Expected little-endian ELF64 libmain.so')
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


def check(path):
    with zipfile.ZipFile(path) as apk:
        bridge = b'Java_app_com_tmlpocket_core_platform_NativeCoreClr_nativeRegisterBridgeActivity'
        if not exports(apk.read('lib/arm64-v8a/libmain.so'), bridge):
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
        missing = {name.replace('MenuChrome/', 'MobileMenu/') for name in drawings} - pe
        if missing:
            raise ValueError(f'No PE mapping for {sorted(missing)}')
        controls = json.loads(apk.read('assets/mobile-controls/control-textures.json'))['textures']
        for entry in controls.values():
            name = entry['file'].rsplit('.', 1)[0]
            if name not in pe or name not in drawings:
                raise ValueError(f'Control sprite unavailable in one interface: {name}')
        for name, (_, _, operations) in list(drawings.items()) + list(extras.items()):
            if not operations or any(len(op) != 5 or op[0] != 'svgPath' or not isinstance(op[1], str) for op in operations):
                raise ValueError(f'Incompatible interface drawing recipe {name}')


if __name__ == '__main__':
    check(sys.argv[1])
