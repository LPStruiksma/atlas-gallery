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
    images = {p.stem: asset(p, 'image/jpeg')
              for p in sorted((HERE.parent / 'trash-1-preflight/photos').glob('*.jpg'))}
    if not images:
        raise FileNotFoundError('Expected the stock fixtures in trash-1-preflight/photos')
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
