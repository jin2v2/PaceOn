"""Compose store posters from real 3x Flutter captures, retaining editable SVGs."""
import argparse
import base64
import hashlib
import html
import json
from pathlib import Path
import shutil
import zipfile
from PIL import Image, ImageDraw, ImageFilter, ImageFont

ROOT = Path(__file__).resolve().parents[1]
REPO = ROOT.parents[2]
CONFIG = ROOT / 'source/design.json'

def font(size, weight='Regular'):
    return ImageFont.truetype(str(ROOT / f'source/fonts/Pretendard-{weight}.otf'), size)

def prepare_assets():
    folder = ROOT / 'source/fonts'
    folder.mkdir(parents=True, exist_ok=True)
    for weight in ('Regular', 'SemiBold', 'Bold'):
        shutil.copyfile(REPO / f'apps/mobile/assets/fonts/Pretendard-{weight}.otf',
                        folder / f'Pretendard-{weight}.otf')
    shutil.copyfile(REPO / 'apps/watch/app/src/main/figma-assets/PRETENDARD-LICENSE.txt',folder / 'OFL.txt')
    logo = Image.open(REPO / 'apps/mobile/assets/home/logo.png').convert('RGBA')
    bounds = logo.getchannel('A').point(lambda a: 255 if a >= 32 else 0).getbbox()
    logo.crop(bounds).save(ROOT / 'source/logo.png')
    shutil.copyfile(REPO / 'apps/mobile/assets/pets/run_rabbit.png', ROOT / 'source/run-rabbit.png')

def build_banner(config):
    entry=config['banner']; palette=config['palette']
    layout=entry['layout']
    image=Image.new('RGB',(1024,500),'#EAE3FF'); draw=ImageDraw.Draw(image)
    draw.ellipse((590,-180,1160,390),fill='#DDD1FC')
    for offset in (0,34,68):
        draw.arc((470+offset,65+offset,1100-offset,695-offset),195,345,fill='#C9B9F3',width=2)
    for i,line in enumerate(entry['title']):
        assert draw.textlength(line,font=font(layout['title_size'],'Bold'))<=500
        draw.text((layout['title_x'],layout['title_y']+i*layout['line_height']),line,font=font(layout['title_size'],'Bold'),
                  fill=palette['ink'] if i==0 else palette['primary'],anchor='lt')
    draw.text((layout['subtitle_x'],layout['subtitle_y']),entry['subtitle'],font=font(layout['subtitle_size']),fill=palette['muted'],anchor='lt')
    logo=Image.open(ROOT/'source/logo.png').convert('RGBA')
    logo.thumbnail((layout['logo_width'],36),Image.Resampling.LANCZOS)
    image.paste(logo,(layout['logo_x'],layout['logo_y']),logo)
    rabbit=Image.open(ROOT/'source/run-rabbit.png').convert('RGBA')
    rabbit.thumbnail((270,270),Image.Resampling.LANCZOS); image.paste(rabbit,(652,112),rabbit)
    output=ROOT/'banner'; output.mkdir(exist_ok=True)
    image.save(output/'feature-graphic.png',optimize=True)
    def uri(path):return 'data:image/png;base64,'+base64.b64encode(path.read_bytes()).decode()
    texts=''.join(f'<text x="{layout["title_x"]}" y="{layout["title_y"]+i*layout["line_height"]-font(layout["title_size"],"Bold").getbbox(line,anchor="ls")[1]}" font-size="{layout["title_size"]}" font-weight="700" fill="{palette["ink"] if i==0 else palette["primary"]}">{html.escape(line)}</text>' for i,line in enumerate(entry['title']))
    subtitle_baseline=layout['subtitle_y']-font(layout['subtitle_size']).getbbox(entry['subtitle'],anchor='ls')[1]
    arcs=''.join(f'<path d="M {580+i*20} {360+i*8} Q 750 250 1050 {445+i*18}" fill="none" stroke="#C9B9F3" stroke-width="2"/>' for i in range(3))
    (ROOT/'source/feature-graphic.svg').write_text(f'''<svg xmlns="http://www.w3.org/2000/svg" width="1024" height="500" viewBox="0 0 1024 500"><title>{html.escape(entry['alt'])}</title>
<style>@font-face{{font-family:Pretendard;src:url('fonts/Pretendard-Regular.otf')}}@font-face{{font-family:Pretendard;src:url('fonts/Pretendard-Bold.otf');font-weight:700}}text{{font-family:Pretendard,'Malgun Gothic',sans-serif}}</style>
<rect width="1024" height="500" fill="#EAE3FF"/><ellipse cx="875" cy="105" rx="285" ry="285" fill="#DDD1FC"/>{arcs}
<image href="{uri(ROOT/'source/logo.png')}" x="{layout['logo_x']}" y="{layout['logo_y']}" width="{logo.width}" height="{logo.height}"/>{texts}
<text x="{layout['subtitle_x']}" y="{subtitle_baseline}" font-size="{layout['subtitle_size']}" fill="{palette['muted']}">{html.escape(entry['subtitle'])}</text>
<image href="{uri(ROOT/'source/run-rabbit.png')}" x="652" y="112" width="270" height="270"/></svg>''',encoding='utf-8')

def build_poster(config, entry, index):
    width, height = config['size']
    palette = config['palette']
    layout = config['poster_text']
    image = Image.new('RGB', (width, height), palette['background'])
    draw = ImageDraw.Draw(image)
    # A quiet lavender field keeps the app UI prominent and the six panels cohesive.
    for y in range(height):
        blend = y / height
        color = tuple(round(a + (b-a)*blend) for a,b in zip((245,242,255),(232,225,253)))
        draw.line((0,y,width,y), fill=color)
    draw.ellipse((750,440,1650,1340), fill='#E3DAFC')
    draw.arc((-490,1100,310,1900), start=260, end=100, fill='#D9CEFA', width=3)
    draw.arc((-445,1145,265,1855), start=260, end=100, fill='#E3DBFB', width=3)
    for line_index, line in enumerate(entry['title']):
        assert draw.textlength(line, font=font(layout['title_size'],'Bold')) <= width-144
        draw.text((layout['title_x'],layout['title_y']+line_index*layout['line_height']), line, font=font(layout['title_size'],'Bold'),
                  fill=palette['primary'] if line_index == 1 else palette['ink'], anchor='lt')
    assert draw.textlength(entry['subtitle'], font=font(layout['subtitle_size'])) <= width-144
    draw.text((layout['subtitle_x'],layout['subtitle_y']), entry['subtitle'], font=font(layout['subtitle_size']), fill=palette['muted'], anchor='lt')
    screen = config['screen']
    source = Image.open(ROOT / f"source/screens/{entry['id']}.png").convert('RGB')
    assert source.size == (1170,2532), 'Use a native 3x capture, never an upscaled golden'
    display_height = round(screen['width'] * source.height / source.width)
    assert screen['y'] + display_height <= height - 24
    source = source.resize((screen['width'],display_height), Image.Resampling.LANCZOS)
    rect = (screen['x'],screen['y'],screen['x']+screen['width']-1,screen['y']+display_height-1)
    shadow = Image.new('RGBA',image.size)
    ImageDraw.Draw(shadow).rounded_rectangle(tuple(value + (20 if i%2 else 0) for i,value in enumerate(rect)),
                                            radius=screen['radius'], fill=(79,55,133,32))
    shadow = shadow.filter(ImageFilter.GaussianBlur(24))
    image = Image.alpha_composite(image.convert('RGBA'),shadow)
    mask = Image.new('L',source.size)
    ImageDraw.Draw(mask).rounded_rectangle((0,0,source.width-1,source.height-1), radius=screen['radius'],fill=255)
    image.paste(source,(screen['x'],screen['y']),mask)
    output = ROOT / 'phone'
    output.mkdir(exist_ok=True)
    image.convert('RGB').save(output / f"{entry['id']}.png", optimize=True)
    build_svg(config,entry,index,display_height)

def build_svg(config,entry,index,screen_height):
    """Standalone editable vectors with the original screen embedded at full resolution."""
    def data_uri(path):
        return 'data:image/png;base64,'+base64.b64encode(path.read_bytes()).decode()
    s = config['screen']; p = config['palette']
    layout = config['poster_text']
    pieces = [f'''<svg xmlns="http://www.w3.org/2000/svg" width="1080" height="1920" viewBox="0 0 1080 1920">
<title>{html.escape(' '.join(entry['title']))}</title><desc>{html.escape(entry['alt'])}</desc>
<defs><style>@font-face{{font-family:Pretendard;src:url('../fonts/Pretendard-Regular.otf')}}
@font-face{{font-family:Pretendard;src:url('../fonts/Pretendard-Bold.otf');font-weight:700}}
text{{font-family:Pretendard,'Malgun Gothic',sans-serif}}</style>
<linearGradient id="bg" x2="0" y2="1"><stop stop-color="#F5F2FF"/><stop offset="1" stop-color="#E8E1FD"/></linearGradient>
<filter id="shadow" x="-20%" y="-20%" width="140%" height="140%"><feDropShadow dx="0" dy="20" stdDeviation="24" flood-color="#4F3785" flood-opacity=".125"/></filter>
<clipPath id="screen"><rect x="{s['x']}" y="{s['y']}" width="{s['width']}" height="{screen_height}" rx="{s['radius']}"/></clipPath></defs>
<rect width="1080" height="1920" fill="url(#bg)"/>
<ellipse cx="1200" cy="890" rx="450" ry="450" fill="#E3DAFC"/>
<path d="M 12 1106 A 400 400 0 0 1 12 1894" fill="none" stroke="#D9CEFA" stroke-width="3"/>''']
    for i,line in enumerate(entry['title']):
        baseline = layout['title_y']+i*layout['line_height']-font(layout['title_size'],'Bold').getbbox(line,anchor='ls')[1]
        pieces.append(f'<text x="{layout["title_x"]}" y="{baseline}" font-size="{layout["title_size"]}" font-weight="700" fill="{p["primary"] if i==1 else p["ink"]}">{html.escape(line)}</text>')
    baseline=layout['subtitle_y']-font(layout['subtitle_size']).getbbox(entry['subtitle'],anchor='ls')[1]
    pieces.append(f'<text x="{layout["subtitle_x"]}" y="{baseline}" font-size="{layout["subtitle_size"]}" fill="{p["muted"]}">{html.escape(entry["subtitle"])}</text>')
    pieces.append(f'<rect x="{s["x"]}" y="{s["y"]}" width="{s["width"]}" height="{screen_height}" rx="{s["radius"]}" fill="white" filter="url(#shadow)"/>')
    pieces.append(f'<image href="{data_uri(ROOT / ("source/screens/"+entry["id"]+".png"))}" x="{s["x"]}" y="{s["y"]}" width="{s["width"]}" height="{screen_height}" clip-path="url(#screen)"/></svg>')
    output = ROOT/'source/posters'; output.mkdir(exist_ok=True)
    (output/f"{entry['id']}.svg").write_text('\n'.join(pieces),encoding='utf-8')

def gallery(config):
    # Local file preview: no fetch, CDN, account, or network dependency.
    cards = '<figure style="grid-column:1/-1"><img style="max-width:1024px" src="../banner/feature-graphic.png" alt="'+html.escape(config['banner']['alt'])+'"><figcaption>배너 · 1024 × 500 · <a href="feature-graphic.svg">편집 가능한 SVG 원본</a></figcaption></figure>'
    cards += ''.join(f'<figure><img src="../phone/{p["id"]}.png" alt="{html.escape(p["alt"])}"><figcaption>{i+1:02d} · {html.escape(" ".join(p["title"]))}<br><a href="posters/{p["id"]}.svg">편집 가능한 SVG 원본</a></figcaption></figure>' for i,p in enumerate(config['posters']))
    cards += ''.join(f'<figure class="watch"><img src="../watch/{p["id"]}.png" alt="{html.escape(p["alt"])}"><figcaption>Wear OS · {p["page"]}</figcaption></figure>' for p in config['watch'])
    (ROOT/'source/index.html').write_text(f'''<!doctype html><html lang="ko"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>PaceOn · Google Play 스크린샷</title>
<style>@font-face{{font-family:Pretendard;src:url('fonts/Pretendard-Regular.otf')}}body{{font-family:Pretendard,sans-serif;background:#f5f2ff;color:#202337;margin:0;padding:40px}}h1{{font-size:32px}}main{{display:grid;grid-template-columns:repeat(auto-fit,minmax(250px,1fr));gap:28px;max-width:1500px}}figure{{margin:0}}img{{display:block;width:100%;border-radius:8px;box-shadow:0 8px 24px #4f378520}}figcaption{{line-height:1.6;padding:12px 2px}}a{{color:#6250d8}}.watch img{{max-width:300px}}</style>
<h1>PaceOn 스토어 스크린샷</h1><p>휴대폰 1080 × 1920 · Wear OS 450 × 450 · 한국어</p><main>{cards}</main></html>''',encoding='utf-8')

def contact_sheet(config):
    canvas = Image.new('RGB',(1560,3110),'#F5F2FF'); draw = ImageDraw.Draw(canvas)
    draw.text((48,36),'PaceOn  /  Google Play',font=font(40,'Bold'),fill='#202337')
    draw.text((48,95),'휴대폰 6장 · Wear OS 4장 · 배너 1장',font=font(25),fill='#68617F')
    for i,p in enumerate(config['posters']):
        source = Image.open(ROOT/f'phone/{p["id"]}.png')
        source.thumbnail((460,818),Image.Resampling.LANCZOS)
        x = 48+(i%3)*502; y = 164+(i//3)*880
        canvas.paste(source,(x,y))
        draw.text((x,y+828),f'{i+1:02d}  '+''.join(p['title']),font=font(20,'SemiBold'),fill='#202337')
    for i,p in enumerate(config['watch']):
        source = Image.open(ROOT/f'watch/{p["id"]}.png'); source.thumbnail((278,278),Image.Resampling.LANCZOS)
        x=48+i*378; y=1960; canvas.paste(source,(x,y))
        draw.text((x,y+288),p['page'],font=font(20),fill='#68617F')
    banner=Image.open(ROOT/'banner/feature-graphic.png')
    banner=banner.resize((1464,715),Image.Resampling.LANCZOS)
    canvas.paste(banner,(48,2345))
    draw.text((48,3070),'Google Play 배너 · 1024 × 500',font=font(20),fill='#68617F')
    canvas.save(ROOT/'preview.png',optimize=True)

def verify(config):
    results=[]
    for category,entries,size in [('phone',config['posters'],(1080,1920)),('watch',config['watch'],(450,450)),('banner',[config['banner']],(1024,500))]:
        for i,entry in enumerate(entries,1):
            path=ROOT/category/f'{entry["id"]}.png'
            with Image.open(path) as image:
                assert image.size==size,(path,image.size)
                assert image.mode=='RGB',(path,image.mode)
                assert image.format=='PNG',(path,image.format)
                if category!='banner':
                    assert all(320<=dimension<=3840 for dimension in image.size)
                    assert max(image.size)/min(image.size)<=2
                if category=='phone':
                    assert image.width*16==image.height*9
                limit=(15 if category=='banner' else 8)*1000*1000
                assert path.stat().st_size<=limit, 'File exceeds requested byte limit'
                assert image.getextrema()!=((0,0),(0,0),(0,0)), 'Black capture'
            results.append({'category':category,'order':i,'file':f'{category}/{path.name}',
                'width':size[0],'height':size[1],'mode':'RGB','alt_text':entry['alt'],
                'bytes':path.stat().st_size,'max_bytes':limit,
                'sha256':hashlib.sha256(path.read_bytes()).hexdigest()})
    (ROOT/'upload-manifest.json').write_text(json.dumps({'locale':'ko-KR','assets':results},ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
    return results

def main():
    parser=argparse.ArgumentParser(); parser.add_argument('--verify-only',action='store_true'); args=parser.parse_args()
    config=json.loads(CONFIG.read_text(encoding='utf-8'))
    if not args.verify_only:
        prepare_assets()
        for i,p in enumerate(config['posters'],1): build_poster(config,p,i)
        build_banner(config)
    results=verify(config)
    if not args.verify_only:
        gallery(config); contact_sheet(config)
        with zipfile.ZipFile(ROOT/'PaceOn-google-play-ko-KR.zip','w',zipfile.ZIP_DEFLATED) as package:
            for entry in results: package.write(ROOT/entry['file'],entry['file'])
            for file in ('upload-manifest.json','README.md'): package.write(ROOT/file,file)
    print(f'Validated {len(results)} RGB PNG assets; phone 1080x1920, Wear OS 450x450, banner 1024x500.')

if __name__=='__main__': main()
