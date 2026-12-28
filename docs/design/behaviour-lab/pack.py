"""Make one local file. Run with Python 3, no network or additional packages."""
import base64
import html as markup
import json
from pathlib import Path
import sys
import re


HERE = Path(__file__).resolve().parent


def asset(path, mime):
    value = base64.b64encode(path.read_bytes()).decode('ascii')
    return 'data:' + mime + ';base64,' + value


def pack():
    html = (HERE / 'index.html').read_text(encoding='utf-8')
    js = (HERE / 'lab.js').read_text(encoding='utf-8')
    css = (HERE / 'lab.css').read_text(encoding='utf-8')
    css = re.sub(r"url\(([^)]+[.]ttf)\)", lambda m: "url(" + asset(HERE / m[1], 'font/ttf') + ")", css)
    # Read only the explicit manifest. Adjacent files are outside the export.
    manifest, _ = json.JSONDecoder().raw_decode(js.split('const fixtures = ', 1)[1])
    keys = [key for row in manifest for key in row[3].split()]
    if len(keys) != 30 or len(set(keys)) != 30 or any(not re.fullmatch('[a-z0-9-]+', k) for k in keys):
        raise ValueError('Expected 30 distinct stock fixture IDs')
    photos = HERE.parent / 'trash-1-preflight/photos'
    images = {k: asset(photos / (k + '.jpg'), 'image/jpeg') for k in keys}
    js = js.replace('const assets = {};', 'const assets = ' + json.dumps(images) + ';')
    html = html.replace('<link rel="stylesheet" href="lab.css">', '<style>' + css + '</style>')
    licences = [markup.escape((HERE / f'../../../app/src/main/res/raw/{face}_ofl.txt').read_text(encoding='utf-8'))
                for face in ['funnel_sans', 'funnel_display']]
    credits = ('<details><summary>Credits and licences</summary><p>Stock fixtures from Lorem Picsum, '
               'Unsplash licence. Funnel Sans and Funnel Display © 2023 The Funnel Project Authors.</p>'
               '<pre style="white-space:pre-wrap">' + '\n'.join(dict.fromkeys(licences)) + '</pre></details>')
    html = html.replace('<a href="#stage">', credits + '<a href="#stage">')
    return html.replace('<script src="lab.js"></script>', '<script>' + js + '</script>')


if __name__ == '__main__':
    Path(sys.argv[1]).write_text(pack(), encoding='utf-8')
