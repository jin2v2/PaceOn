"""Capture the unchanged Wear OS Compose UI from the offline debug activity."""
import argparse
import json
from pathlib import Path
import subprocess
import time
from PIL import Image

ROOT = Path(__file__).resolve().parents[1]
REPO = ROOT.parents[2]

def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--adb', required=True)
    parser.add_argument('--serial', default='emulator-5580')
    args = parser.parse_args()
    adb = [args.adb, '-s', args.serial]
    def command(*parts):
        result = subprocess.run([*adb, *parts], capture_output=True)
        if result.returncode:
            raise RuntimeError((result.stdout+result.stderr).decode(errors='replace'))
        return result.stdout
    boot = command('shell', 'getprop', 'sys.boot_completed').strip()
    if boot != b'1':
        raise RuntimeError('Wear emulator has not completed booting')
    apk = REPO / 'apps/watch/app/build/outputs/apk/debug/app-debug.apk'
    print(command('install', '-r', str(apk)).decode().strip())
    config = json.loads((ROOT / 'source/design.json').read_text(encoding='utf-8'))
    output = ROOT / 'watch'
    output.mkdir(parents=True, exist_ok=True)
    for entry in config['watch']:
        command('shell', 'am', 'force-stop', 'com.isixs.paceon')
        command('shell', 'input', 'keyevent', 'KEYCODE_WAKEUP')
        print(command('shell', 'am', 'start', '-W', '-n',
            'com.isixs.paceon/com.isixs.paceon.watch.StoreScreenshotActivity', '--es', 'page', entry['page']).decode().strip())
        time.sleep(1.6)
        destination = output / f"{entry['id']}.png"
        with destination.open('wb') as stream:
            subprocess.run([*adb, 'exec-out', 'screencap', '-p'], stdout=stream, check=True)
        with Image.open(destination) as image:
            if image.size != (450, 450):
                raise RuntimeError(f'Expected native 450x450 screenshot; got {image.size}')
            # Change PNG encoding only; no resize, masks, overlays, or pixel edits.
            image.convert('RGB').save(destination)
        print(f'Captured {destination.name}')

if __name__ == '__main__':
    main()
