"""Genera o edita imágenes con FLUX.2 klein 4B en el ComfyUI local (http://127.0.0.1:8188).
  python flux.py gen  <prefijo> <semilla> <prompt.txt> [ancho alto]
  python flux.py edit <prefijo> <semilla> <prompt.txt> <imagen_ref en datos/input>
"""
import json, sys, time, urllib.request

U = 'http://127.0.0.1:8188'
modo, pref, sem, fp = sys.argv[1], sys.argv[2], int(sys.argv[3]), sys.argv[4]
texto = open(fp, encoding='utf-8').read().strip()
n = lambda t, **k: {'class_type': t, 'inputs': k}

g = {
    '1': n('UNETLoader', unet_name='flux-2-klein-4b.safetensors', weight_dtype='default'),
    '2': n('CLIPLoader', clip_name='qwen_3_4b.safetensors', type='flux2', device='default'),
    '3': n('VAELoader', vae_name='flux2-vae.safetensors'),
    '4': n('CLIPTextEncode', clip=['2', 0], text=texto),
    '5': n('CLIPTextEncode', clip=['2', 0], text=''),
    '7': n('KSamplerSelect', sampler_name='euler'),
    '8': n('RandomNoise', noise_seed=sem),
    '20': n('VAEDecode', samples=['10', 0], vae=['3', 0]),
    '21': n('SaveImage', images=['20', 0], filename_prefix=pref),
}

if modo == 'gen':
    w, h = (int(sys.argv[5]), int(sys.argv[6])) if len(sys.argv) > 6 else (1024, 1024)
    g['6'] = n('CFGGuider', model=['1', 0], positive=['4', 0], negative=['5', 0], cfg=1.0)
    g['9'] = n('EmptyFlux2LatentImage', width=w, height=h, batch_size=1)
    g['11'] = n('Flux2Scheduler', steps=4, width=w, height=h)
else:
    ref = sys.argv[5]
    g['12'] = n('LoadImage', image=ref)
    g['13'] = n('VAEEncode', pixels=['12', 0], vae=['3', 0])
    g['14'] = n('ReferenceLatent', conditioning=['4', 0], latent=['13', 0])
    g['15'] = n('ReferenceLatent', conditioning=['5', 0], latent=['13', 0])
    g['16'] = n('GetImageSize', image=['12', 0])
    g['6'] = n('CFGGuider', model=['1', 0], positive=['14', 0], negative=['15', 0], cfg=1.0)
    g['9'] = n('EmptyFlux2LatentImage', width=['16', 0], height=['16', 1], batch_size=1)
    g['11'] = n('Flux2Scheduler', steps=4, width=['16', 0], height=['16', 1])
g['10'] = n('SamplerCustomAdvanced', noise=['8', 0], guider=['6', 0], sampler=['7', 0], sigmas=['11', 0], latent_image=['9', 0])


def pide(r, d=None):
    q = urllib.request.Request(U + r, json.dumps(d).encode() if d else None, {'Content-Type': 'application/json'})
    try:
        return json.load(urllib.request.urlopen(q, timeout=30))
    except urllib.error.HTTPError as x:
        print('ERROR', x.read().decode()[:2500]); raise SystemExit(1)


for _ in range(120):
    try: pide('/system_stats'); break
    except SystemExit: raise
    except Exception: time.sleep(2)
t = time.time(); i = pide('/prompt', {'prompt': g})['prompt_id']
while True:
    time.sleep(2); h = pide('/history/' + i)
    if i in h:
        s = h[i]['status']
        imgs = [o['filename'] for v in h[i].get('outputs', {}).values() for o in v.get('images', [])]
        print(s['status_str'], round(time.time() - t), 's', imgs)
        if s['status_str'] != 'success': print(json.dumps(s['messages'][-1])[:2500])
        break
