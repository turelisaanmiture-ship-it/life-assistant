#!/usr/bin/env python3
"""Export the pinned Reicon subset to Android vectors; keep canonical geometry."""
import argparse
import hashlib
import json
import re
from pathlib import Path
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1] / 'android-app'
BLOB = 'aea1216adffee78a9ebf4781ca93813759a97fb9'
ICONS = {
    'wallet': 'money/wallet', 'ledger': 'money/bill-list', 'plan': 'time/calendar-check', 'ai': 'ui/sparkles',
    'health': 'medicine/heart-pulse', 'weight': 'devices/scale2', 'me': 'users/user',
    'plus': 'ui/plus', 'more': 'ui/more-h', 'close': 'ui/xmark',
    'back': 'arrows/chevron-left', 'next': 'arrows/chevron-right', 'down': 'arrows/chevron-down',
    'send': 'arrows/arrow-up', 'keyboard': 'devices/keyboard', 'voice': 'video/soundwave',
    'mic': 'video/microphone', 'image': 'video/gallery', 'camera': 'video/camera',
    'note': 'notes/notes', 'backup': 'notes/archive', 'key': 'security/key',
    'bell': 'notifications/bell', 'search': 'ui/magnifier', 'food': 'food/fork-knife',
    'water': 'nature/droplet', 'transport': 'parts/bus', 'shopping': 'shopping/bag',
}


def vector(code):
    svg = ET.fromstring('<svg>' + code + '</svg>')
    result = ET.Element('vector', {'xmlns:android': 'http://schemas.android.com/apk/res/android',
        'android:width': '24dp', 'android:height': '24dp', 'android:viewportWidth': '24', 'android:viewportHeight': '24'})
    for element in svg:
        if element.tag == 'path':
            path = element.attrib['d']
        elif element.tag == 'line':
            path = 'M' + element.attrib['x1'] + ',' + element.attrib['y1'] + ' L' + element.attrib['x2'] + ',' + element.attrib['y2']
        elif element.tag == 'polyline':
            points = re.split(r'[\s,]+', element.attrib['points'].strip())
            path = 'M' + points[0] + ',' + points[1] + ''.join(' L' + x + ',' + y for x, y in zip(points[2::2], points[3::2]))
        elif element.tag == 'rect':
            x, y, w, h = (float(element.get(key, '0')) for key in ['x', 'y', 'width', 'height'])
            rx = min(float(element.get('rx', element.get('ry', '0'))), w / 2)
            ry = min(float(element.get('ry', element.get('rx', '0'))), h / 2)
            path = f'M{x+rx},{y} H{x+w-rx} A{rx},{ry} 0 0 1 {x+w},{y+ry} V{y+h-ry} A{rx},{ry} 0 0 1 {x+w-rx},{y+h} H{x+rx} A{rx},{ry} 0 0 1 {x},{y+h-ry} V{y+ry} A{rx},{ry} 0 0 1 {x+rx},{y} Z'
        else:
            raise ValueError('Unsupported canonical SVG element: ' + element.tag)
        attrs = {'android:pathData': path, 'android:fillColor': '#00000000' if element.get('fill') == 'none' else '#FF000000'}
        if element.get('fill-rule') == 'evenodd':
            attrs['android:fillType'] = 'evenOdd'
        if element.get('opacity') or element.get('fill-opacity'):
            attrs['android:fillAlpha'] = str(float(element.get('opacity', '1')) * float(element.get('fill-opacity', '1')))
        if element.get('stroke') and element.get('stroke') != 'none':
            attrs.update({'android:strokeColor': '#FF000000', 'android:strokeWidth': element.get('stroke-width', '1')})
            for source, target in [('stroke-linecap', 'strokeLineCap'), ('stroke-linejoin', 'strokeLineJoin'), ('stroke-miterlimit', 'strokeMiterLimit')]:
                if element.get(source):
                    attrs['android:' + target] = element.get(source)
        ET.SubElement(result, 'path', attrs)
    ET.indent(result)
    return ET.tostring(result, encoding='unicode')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('dataset', type=Path, help='Reicon data/icon-data.json at the pinned Git blob')
    args = parser.parse_args()
    raw = args.dataset.read_bytes()
    if hashlib.sha1(b'blob ' + str(len(raw)).encode() + b'\0' + raw).hexdigest() != BLOB:
        parser.error('Reicon dataset does not match the pinned Git blob')
    data = json.loads(raw)
    output = {}
    for alias, source in ICONS.items():
        category, name = source.split('/')
        code = data['categories'][category]['icons'][name]['weights']['Outline']['code']
        output[alias] = '<?xml version="1.0" encoding="utf-8"?>\n<!-- Reicon Outline: ' + source + '. Credits: licenses/reicon-MIT.txt. -->\n' + vector(code) + '\n'
    destination = ROOT / 'app/src/main/res/drawable'
    destination.mkdir(parents=True, exist_ok=True)
    for alias, xml in output.items():
        (destination / ('reicon_' + alias + '.xml')).write_text(xml)
    (ROOT / 'licenses/reicon-icons.tsv').write_text('app_name\treicon_name\tweight\tdataset_git_blob\n' + ''.join(alias + '\t' + source + '\tOutline\t' + BLOB + '\n' for alias, source in ICONS.items()))
    (ROOT / 'app/src/main/java/cn/afei/jiji/app/ReiconIcons.kt').write_text('''package cn.afei.jiji.app

import androidx.annotation.DrawableRes
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import cn.afei.jiji.R

/** Canonical Reicon Outline geometry exported to Android vector resources. */
@DrawableRes internal fun reiconResource(name: String): Int = when (name) {
''' + ''.join('    "' + name + '" -> R.drawable.reicon_' + name + '\n' for name in ICONS) + '''    else -> R.drawable.reicon_more
}

@Composable fun ReiconIcon(name: String, modifier: Modifier = Modifier.size(21.dp), color: Color = Forest) {
    Icon(painterResource(reiconResource(name)), contentDescription = null, modifier = modifier, tint = color)
}
''')
    print('Exported', len(output), 'canonical Reicon Outline assets; dataset SHA verified.')


if __name__ == '__main__':
    main()
