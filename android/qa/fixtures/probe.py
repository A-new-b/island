"""Offline Android UI sample. Runs only against the separate Island debug fixture on AOSP 35."""
from __future__ import annotations

import argparse
import json
import re
import statistics
import subprocess
import time
import xml.etree.ElementTree as ET

DEVICE = 'emulator-5576'
EXPECTED_AVD = 'Island_AOSP35'
PKG = 'app.island.plus.fixture'
ACTIVITY = PKG + '/app.island.plus.MainActivity'
RUNNER = PKG + '.test/app.island.plus.PilotRunner'


def parse_args():
    parser = argparse.ArgumentParser()
    parser.add_argument('--adb', default=r'E:\IslandTools\sdk\platform-tools\adb.exe')
    parser.add_argument('--run', action='store_true', help='perform the benchmark in the dedicated test package')
    parser.add_argument('--mode', choices=('baseline', 'verify', 'feed', 'oversize', 'comparison', 'capacity', 'cache'), default='feed')
    parser.add_argument('--samples', type=int, choices=(1, 3, 5), default=3)
    return parser.parse_args()


def field(text, pattern):
    found = re.search(pattern, text)
    if not found:
        raise RuntimeError('Missing field: ' + pattern)
    return int(found.group(1))


def metrics(text):
    total = field(text, r'Total frames rendered:\s*(\d+)')
    slow = field(text, r'Janky frames:\s*(\d+)')
    if total <= 0 or slow > total:
        raise RuntimeError('No usable frame sample')
    return {'frames': total, 'janky': slow,
            'p50_ms': field(text, r'50th percentile:\s*(\d+)ms'),
            'p95_ms': field(text, r'95th percentile:\s*(\d+)ms')}


def emit(**values):
    print(json.dumps(values), flush=True)


def run(args):
    def shell(*tokens, timeout=40):
        p = subprocess.run([args.adb, '-s', DEVICE, 'shell', *tokens],
                           capture_output=True, timeout=timeout, check=True)
        return p.stdout.decode('utf-8', 'replace').replace('\r', '').strip()

    def identity():
        if shell('getprop', 'ro.boot.qemu.avd_name') != EXPECTED_AVD:
            raise RuntimeError('Incorrect device')
        if RUNNER + ' (target=' + PKG + ')' not in shell('pm', 'list', 'instrumentation'):
            raise RuntimeError('Dedicated runner not installed')

    def prepare(mode, size):
        identity()
        shell('am', 'force-stop', PKG)
        result = shell('am', 'instrument', '-w', '-e', 'mode', mode, '-e', 'size', str(size), RUNNER)
        if 'PASS_' + mode + '_' + str(size) not in result:
            codes = re.findall(r'INSTRUMENTATION_(?:CODE|RESULT): (?:failure=)?[\w@#.-]+', result)
            raise RuntimeError('Dedicated fixture failed: ' + str(codes[:4]))
        emit(mode=mode, size=size, fixture='pass')
        return result

    def focus():
        data = shell('dumpsys', 'window')
        if not re.search(r'mCurrentFocus=Window\{[^\n]*' + re.escape(ACTIVITY), data):
            raise RuntimeError('Fixture not foreground')

    def titles():
        focus()
        data = shell('-tt', 'uiautomator', 'dump', '/dev/tty')
        start, end = data.find('<hierarchy'), data.rfind('</hierarchy>')
        if not 0 <= start < end:
            raise RuntimeError('No UI tree')
        nodes = ET.fromstring(data[start:end + len('</hierarchy>')]).iter('node')
        return [int(m.group(1)) for n in nodes if n.get('package') == PKG
                if (m := re.search(r'^样本(\d+) · ', n.get('text', '')))]

    def launch():
        identity()
        shell('am', 'force-stop', PKG)
        time.sleep(.4)
        data = shell('am', 'start', '-W', '-n', ACTIVITY)
        if 'Status: ok' not in data or 'LaunchState: COLD' not in data:
            raise RuntimeError('Not a cold launch')
        time.sleep(1.3)
        return field(data, r'TotalTime:\s*(\d+)')

    if args.mode == 'cache':
        identity()
        if shell('cmd', 'connectivity', 'airplane-mode') != 'enabled' or \
                'Wifi is disabled' not in shell('cmd', 'wifi', 'status'):
            raise RuntimeError('Use the offline test AVD')
        if '720x1560' not in shell('wm', 'size') or '300' not in shell('wm', 'density'):
            raise RuntimeError('Unexpected device metrics')
        for size in (2, 6, 60, 294):
            timings = []
            for _ in range(args.samples):
                result = prepare('cache', size)
                if 'cache_results=unchanged_before_release,added_six,no_charge,no_key' not in result:
                    raise RuntimeError('Missing cache or budget assertions')
                timings.append(field(result, r'cache_draw_ms=(\d+)'))
            emit(size=size, after=size + 6, extra_usage=0, release_to_draw_ms=timings,
                 median_ms=statistics.median(timings))
        return
    if args.mode != 'feed':
        prepare(args.mode, 60)
        return
    if '720x1560' not in shell('wm', 'size'):
        raise RuntimeError('Unexpected display')
    for size in (6, 60, 300):
        prepare('feed', size)
        startup = [launch() for _ in range(args.samples)]
        first = titles()
        if not first or first[0] != 1:
            raise RuntimeError('First sample not on screen')
        shell('dumpsys', 'gfxinfo', PKG, 'reset')
        for _ in range(3):
            focus()
            shell('input', 'swipe', '320', '1180', '320', '400', '610')
            time.sleep(.7)
        frames = metrics(shell('dumpsys', 'gfxinfo', PKG))
        last = titles()
        if not last or last == first:
            raise RuntimeError('The list did not scroll')
        launch()
        again = titles()
        emit(mode='feed', size=size, startup_ms=startup, median_ms=statistics.median(startup),
             last=last, restored=again, same=last == again, **frames)
        if last != again:
            raise RuntimeError('Viewport did not survive a cold restart')
    shell('am', 'force-stop', PKG)


if __name__ == '__main__':
    params = parse_args()
    if params.run:
        run(params)
    else:
        assert metrics('Total frames rendered: 100\nJanky frames: 4 (4.0%)\n50th percentile: 11ms\n95th percentile: 21ms')['janky'] == 4
        emit(mode='self-test', result='ok')
