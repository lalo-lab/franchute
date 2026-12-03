"""Anima la foto del profe con Wan 2.2 TI2V 5B en el ComfyUI local. Guarda los cuadros como PNG.
python wan_clip.py <prefijo> <semilla> <prompt.txt> <imagen en datos/input> [lado=704] [cuadros=121] [pasos=30]
"""
import json, sys, time, urllib.request

U = 'http://127.0.0.1:8188'
pref, sem, fp, ref = sys.argv[1], int(sys.argv[2]), sys.argv[3], sys.argv[4]
lado = int(sys.argv[5]) if len(sys.argv) > 5 else 704
cuadros = int(sys.argv[6]) if len(sys.argv) > 6 else 121
pasos = int(sys.argv[7]) if len(sys.argv) > 7 else 30
texto = open(fp, encoding='utf-8').read().strip()
NEG = ('bright colors, overexposed, static, blurred details, subtitles, text, watermark, worst quality, low quality, '
       'jpeg artifacts, ugly, deformed, extra fingers, disfigured face, distorted mouth, teeth artifacts, camera movement, zoom')
n = lambda t, **k: {'class_type': t, 'inputs': k}
g = {
    '1': n('UNETLoader', unet_name='wan2.2_ti2v_5B_fp16.safetensors', weight_dtype='default'),
    '2': n('CLIPLoader', clip_name='umt5_xxl_fp8_e4m3fn_scaled.safetensors', type='wan', device='default'),
    '3': n('VAELoader', vae_name='wan2.2_vae.safetensors'),
    '4': n('ModelSamplingSD3', model=['1', 0], shift=8.0),
    '5': n('CLIPTextEncode', clip=['2', 0], text=texto),
    '6': n('CLIPTextEncode', clip=['2', 0], text=NEG),
    '7': n('LoadImage', image=ref),
    '8': n('Wan22ImageToVideoLatent', vae=['3', 0], width=lado, height=lado, length=cuadros, batch_size=1, start_image=['7', 0]),
    '9': n('KSampler', model=['4', 0], positive=['5', 0], negative=['6', 0], latent_image=['8', 0], seed=sem,
           steps=pasos, cfg=5.0, sampler_name='uni_pc', scheduler='simple', denoise=1.0),
    '10': n('VAEDecode', samples=['9', 0], vae=['3', 0]),
    '11': n('SaveImage', images=['10', 0], filename_prefix=pref),
}

def pide(r, d=None):
    q = urllib.request.Request(U + r, json.dumps(d).encode() if d else None, {'Content-Type': 'application/json'})
    try:
        return json.load(urllib.request.urlopen(q, timeout=30))
    except urllib.error.HTTPError as x:
        print('ERROR', x.read().decode()[:2500]); raise SystemExit(1)

for _ in range(150):
    try: pide('/system_stats'); break
    except SystemExit: raise
    except Exception: time.sleep(2)
t = time.time(); i = pide('/prompt', {'prompt': g})['prompt_id']
while True:
    time.sleep(5); h = pide('/history/' + i)
    if i in h:
        s = h[i]['status']; imgs = [o['filename'] for v in h[i].get('outputs', {}).values() for o in v.get('images', [])]
        print(s['status_str'], round(time.time() - t), 's', len(imgs), 'cuadros', imgs[:1])
        if s['status_str'] != 'success': print(json.dumps(s['messages'][-1])[:2500])
        break
