"""Arma los cuadros del avatar: pega solo la zona de la boca (y de los ojos para el parpadeo)
de cada edición sobre la foto base, con bordes suaves, para que nada más cambie entre cuadros.
python make_frames.py <carpeta_output_comfy> <base.png> <carpeta_assets> [hoja.jpg]
"""
import sys, os
from PIL import Image, ImageDraw, ImageFilter

out_dir, base_png, assets = sys.argv[1], sys.argv[2], sys.argv[3]
sheet = sys.argv[4] if len(sys.argv) > 4 else None
S = 1024
base = Image.open(base_png).convert('RGB').resize((S, S))

# Zonas en coordenadas de 1024x1024 (cara centrada). Se ajustan por cara con MOUTH/EYES.
MOUTH = tuple(int(v) for v in os.environ.get('MOUTH', '400,500,640,720').split(','))
EYES = tuple(int(v) for v in os.environ.get('EYES', '300,300,740,440').split(','))

def mask(box, feather=22):
    m = Image.new('L', (S, S), 0)
    ImageDraw.Draw(m).ellipse(box, fill=255)
    return m.filter(ImageFilter.GaussianBlur(feather))

def latest(prefix):
    files = sorted(f for f in os.listdir(out_dir) if f.startswith(prefix + '_') and f.endswith('.png'))
    return Image.open(os.path.join(out_dir, files[-1])).convert('RGB').resize((S, S)) if files else None

order = ['rest', 'A', 'E', 'I', 'O', 'U', 'F']   # igual que Visemes.kt
mm, em = mask(MOUTH), mask(EYES, 14)
blink = latest('v_blink')
os.makedirs(assets, exist_ok=True)
frames = []
for i, v in enumerate(order):
    img = base.copy() if v == 'rest' else Image.composite(latest('v_' + v), base, mm)
    for b in (0, 1):
        f = Image.composite(blink, img, em) if (b and blink) else img
        f = f.resize((768, 768), Image.LANCZOS)
        f.save(os.path.join(assets, f'boca_{i}{"_b" if b else ""}.jpg'), quality=86)
        if not b: frames.append(f)

if sheet:  # hoja de control: recorte de la boca de cada cuadro
    crops = [f.crop((MOUTH[0] * 3 // 4 - 40, MOUTH[1] * 3 // 4 - 60, MOUTH[2] * 3 // 4 + 40, MOUTH[3] * 3 // 4 + 20)) for f in frames]
    if blink: crops.append(Image.composite(blink, base, em).resize((768, 768)).crop((EYES[0]*3//4, EYES[1]*3//4 - 40, EYES[2]*3//4, EYES[3]*3//4 + 40)))
    w = sum(c.width for c in crops); h = max(c.height for c in crops)
    s = Image.new('RGB', (w, h), 'white'); x = 0
    for c in crops: s.paste(c, (x, 0)); x += c.width
    s.save(sheet, quality=85)
print('ok', len(order) * 2, 'cuadros en', assets)
