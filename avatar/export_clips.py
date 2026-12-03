"""Pasa los cuadros PNG de Wan (ComfyUI) a JPG de 512 px en assets/avatar/<clip>/.
python export_clips.py <carpeta_output_comfy> <carpeta_assets_avatar> idle=clip_idle talk1=clip_talk1 ...
"""
import sys, os, shutil
from PIL import Image

src, dst = sys.argv[1], sys.argv[2]
for arg in sys.argv[3:]:
    name, prefix = arg.split('=')
    files = sorted(f for f in os.listdir(src) if f.startswith(prefix + '_') and f.endswith('.png'))
    out = os.path.join(dst, name)
    shutil.rmtree(out, ignore_errors=True); os.makedirs(out)
    ims = [Image.open(os.path.join(src, f)).convert('RGB').resize((512, 512), Image.LANCZOS) for f in files]
    # Bucle sin costura: los últimos K cuadros se funden con los primeros K y se quitan del final,
    # así el último cuadro desemboca en el primero (se reproduce siempre hacia adelante).
    K = 16
    n = len(ims) - K
    for i in range(K):
        a = (i + 1) / (K + 1)
        ims[i] = Image.blend(ims[n + i], ims[i], a)
    for i, im in enumerate(ims[:n]):
        im.save(os.path.join(out, f'{i:03d}.jpg'), quality=82)
    print(name, n, 'cuadros')
