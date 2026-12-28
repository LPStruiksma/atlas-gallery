"""Python 3 + Playwright Chromium. Set CHROMIUM for a system browser."""
import json
import os
from pathlib import Path
import tempfile

from playwright.sync_api import sync_playwright
from pack import HERE, pack


def midpoint(locator):
    box = locator.bounding_box()
    return box['x'] + box['width']/2, box['y'] + box['height']/2


def replay(browser, source, width, height, reduced):
    page = browser.new_page(viewport={'width': width, 'height': height}, has_touch=True,
                            is_mobile=True, reduced_motion='reduce' if reduced else 'no-preference')
    page.set_default_timeout(3000)
    errors = []
    page.on('pageerror', lambda error: errors.append(str(error)))
    page.on('request', lambda r: errors.append(r.url) if r.url.startswith(('http:', 'https:')) else None)
    page.goto(source.as_uri())
    page.evaluate('document.fonts.ready')
    find = page.locator
    js = page.evaluate

    def choose(action):
        find(f'[data-a="{action}"]').first.click()

    def start(index):
        page.select_option('#routes', str(index))
        page.evaluate('window.scrollTo(0,0)')

    def drag(target, dx, dy, hold=False):
        x, y = midpoint(find(target).first)
        page.mouse.move(x, y)
        page.mouse.down()
        if hold:
            page.wait_for_timeout(470)
        page.mouse.move(x+dx, y+dy, steps=10)
        page.wait_for_timeout(100)
        page.mouse.up()

    def same():
        assert js("""state.photo.key===document.querySelector('.thumb[aria-current=true]').dataset.id
                       && state.photo.src===document.querySelector('#mainPhoto').getAttribute('src')""")
        page.wait_for_timeout(200)
        assert abs(midpoint(find('.thumb[aria-current=true]'))[0] - midpoint(find('.strip'))[0]) < 1

    assert js('library.length') == 30
    if source.name == 'standalone.html':
        assert js('Object.keys(assets).length===30 && library.every(p=>assets[p.key])')
    assert js("Array.from(document.fonts).every(f=>f.status==='loaded')")
    assert js("Array.from(document.querySelectorAll('.tile img')).every(i=>i.naturalWidth>0)")
    assert js('cuts()') == reduced
    for level in range(6):
        choose('view')
        choose(f'level:{level}')
        assert js('state.level') == level
        assert find('.tile').count() == 30
        if level >= 3:
            assert js("getComputedStyle($('.grid')).gridTemplateColumns.split(' ').length") == [7, 12, 28][level-3]
        else:
            assert js("""[...document.querySelectorAll('.photos .tile')].every(el=>{
                const r=el.getBoundingClientRect();return Math.abs(r.width/r.height-lookup(el.dataset.k).ratio)<.03;
            })""")

    start(0)
    x, y = midpoint(find('.hero').first)
    cdp = page.context.new_cdp_session(page)
    for distance in [104, 85, 50, 25, 16, 11]:
        points = [{'id': i, 'x': x+d, 'y': y} for i, d in enumerate([-distance, distance])]
        cdp.send('Input.dispatchTouchEvent', {'type': 'touchStart' if distance == 104 else 'touchMove',
                                              'touchPoints': points})
    cdp.send('Input.dispatchTouchEvent', {'type': 'touchEnd', 'touchPoints': []})
    assert js('state.level') == 5 and js('state.anchor') == 's-coast'

    start(1)
    assert js('current.every((p,i)=>!i||current[i-1].size>=p.size)')
    choose('direction')
    assert js('current.every((p,i)=>!i||current[i-1].size<=p.size)')
    choose('sort')
    choose('order:3')
    order = js("current.map(p=>p.key)")
    choose('direction')
    assert js("current.map(p=>p.key)") != order

    start(2)
    order = js("current.map(p=>p.key)")
    drag('.strip', -105, 0)
    same()
    assert js('current.indexOf(state.photo)') == 16
    for index in [18, 15]:
        find('.thumb').nth(index).click()
        assert js('current.indexOf(state.photo)') == index
    page.wait_for_timeout(310)
    same()
    selected = js('state.photo.key')
    choose('back')
    assert js('document.activeElement.dataset.k') == selected
    assert js('current.map(p=>p.key)') == order

    # Interrupt a fling before it has settled, then reverse direction.
    start(2)
    x, y = midpoint(find('.strip'))
    page.mouse.move(x, y)
    page.mouse.down()
    page.mouse.move(x+90, y, steps=4)
    page.mouse.up()
    page.mouse.move(x, y)
    page.mouse.down()
    page.mouse.move(x-43, y, steps=5)
    page.wait_for_timeout(90)
    page.mouse.up()
    same()
    centre = js('state.photo.key')
    page.wait_for_timeout(310)
    assert js('state.photo.key') == centre

    start(3)
    find('.media').click()
    page.wait_for_timeout(320)
    assert js('state.quiet')
    find('.media').click()
    page.wait_for_timeout(320)
    assert not js('state.quiet')
    drag('.media', -95, 0)
    assert js('state.photo.key') == 's-sand'
    same()
    find('.media').dblclick()
    assert js('state.zoom') == 2.31
    find('.media').click()
    page.wait_for_timeout(330)
    assert js('state.quiet')
    for control in ['reduce', 'theme', 'scale', 'theme', 'scale', 'reduce']:
        page.click('#' + control)
        assert js('state.quiet && state.zoom===2.31')
    page.evaluate('window.scrollTo(0,0)')
    drag('.media', 0, 100)
    assert js('state.zoom===2.31 && !!state.photo')
    find('.media').dblclick()
    assert js('state.zoom') == 1
    drag('.media', 0, -100)
    assert js('state.details')
    page.keyboard.press('Escape')
    assert js('!state.details && !!state.photo')
    drag('.media', 0, 95)
    assert js("!state.photo && state.anchor==='s-sand'")

    start(4)
    choose('album:Albums')
    choose('albumSort')
    assert js('state.byCount')
    choose('album:Camera')
    assert find('.tile').count() == 12
    find('.tile').first.click()
    choose('back')
    choose('back')
    assert js("state.page==='Albums'")
    choose('search')
    find('#query').fill('coast')
    assert find('.tile').count() == 6
    find('.tile').first.click()
    choose('back')
    assert find('#query').input_value() == 'coast'

    start(5)
    drag('.hero', 0, 112, True)
    assert js("state.select && state.selected.size>1")
    selected_ids = js('[...state.selected]')
    find('#rating button').nth(2).click()
    choose('saveSelection')
    assert js('!state.select && state.selected.size===0')
    find('.tile').first.click()
    before = js('state.photo.key')
    choose('trash')
    assert js('current.length') == 29
    for control in ['reduce', 'theme', 'scale', 'theme', 'scale', 'reduce']:
        page.click('#' + control)
        assert find('[data-a=undo]').count() == 1
    choose('undo')
    assert js('current.length') == 30 and js('state.photo.key') == before

    start(6)
    page.click('#scale')
    page.click('#theme')
    assert js("$('#phone').className.includes('big')")
    assert js("$('.page').scrollWidth===$('.page').clientWidth")
    page.evaluate('window.scrollTo(0,0)')
    assert js("$('.slab').scrollWidth <= $('.slab').clientWidth")
    find('.tile').first.focus()
    page.keyboard.press('Enter')
    page.keyboard.press('ArrowRight')
    page.keyboard.press('Escape')
    assert js('document.activeElement.dataset.k') == 'santorini'
    assert js("document.body.scrollWidth <= window.innerWidth")
    page.click('#layer summary')
    image = HERE.parent / 'trash-1-preflight/photos/garda.jpg'
    page.set_input_files('#upload', str(image))
    page.wait_for_selector('#compare:visible')
    assert 'Different aspect ratio' in find('#ratio').inner_text()
    page.click('#clear')
    page.fill('#notes', 'A test observation')
    find('#rating button').nth(1).click()
    with page.expect_download() as save:
        page.click('#download')
    receipt = json.loads(save.value.path().read_bytes())
    assert len(receipt['records']) == 7
    selection = receipt['records'][5]
    assert selection['result'] == 'Differs'
    assert selection['observed']['selecting'] is True
    assert selection['observed']['selectedIds'] == selected_ids
    assert receipt['records'][6]['observed']['selecting'] is False
    assert receipt['records'][6]['observed']['selectedIds'] == []
    assert receipt['records'][6]['note'] == 'A test observation'
    assert receipt['records'][6]['result'] == 'Matches'
    assert 'data:' not in json.dumps(receipt)
    assert not errors, errors
    page.close()
    print(f'PASS {source.name} {width}x{height}, reduced motion {reduced}')


if __name__ == '__main__':
    with tempfile.TemporaryDirectory() as tmp, sync_playwright() as pw:
        browser = pw.chromium.launch(executable_path=os.environ.get('CHROMIUM'))
        print('Chromium', browser.version)
        packed = Path(tmp) / 'standalone.html'
        packed.write_text(pack(), encoding='utf-8')
        for args in [(HERE / 'index.html', 1280, 960, False), (packed, 360, 780, True), (packed, 390, 844, False)]:
            replay(browser, *args)
        browser.close()
