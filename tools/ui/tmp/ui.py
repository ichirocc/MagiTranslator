"""Drives the app on an emulator through adb and prints what each screen says (issue 195, temporary)."""
import subprocess, re, sys, time, base64, io, xml.etree.ElementTree as ET
P = 'com.magi.translator'; A = 'nie.translator.rtranslator'
def sh(*a, t=60, raw=False):
    r = subprocess.run(['adb', 'shell', *a], capture_output=True, timeout=t)
    return r.stdout if raw else r.stdout.decode('utf8', 'replace') + r.stderr.decode('utf8', 'replace')
def root(c, t=60): return sh('su 0 sh -c ' + "'" + c + "'", t=t)
def dump():
    for _ in range(4):
        sh('uiautomator dump /sdcard/u.xml'); x = sh('cat /sdcard/u.xml')
        i = x.find('<?xml')
        if i >= 0:
            try: return [n.attrib for n in ET.fromstring(x[i:x.rindex('>') + 1].encode()).iter('node')]
            except ET.ParseError: pass
        time.sleep(1)
    return []
def box(n): return list(map(int, re.findall(r'-?\d+', n['bounds'])))
def label(n): return (n.get('text') or n.get('content-desc') or '').strip()
def texts(ns=None): return [label(n) + ('' if n.get('checkable') != 'true' else '[' + ('x' if n['checked'] == 'true' else ' ') + ']') for n in (ns or dump()) if label(n) or n.get('checkable') == 'true']
def say(name, ns=None): print('UI\t' + name + '\t' + ' | '.join(t.replace('\n', '⏎') for t in texts(ns)), flush=True)
def find(pat, ns=None):
    for n in ns or dump():
        if re.search(pat, label(n)): return n
def tap(pat, long=False, scroll=0):
    for k in range(scroll + 1):
        n = find(pat)
        if n:
            l, t, r, b = box(n); x, y = str((l + r) // 2), str((t + b) // 2)
            sh('input', *(['swipe', x, y, x, y, '900'] if long else ['tap', x, y])); time.sleep(1.5); return True
        if k < scroll: sh('input swipe 540 1700 540 700 300'); time.sleep(.8)
    print('UI\tNOT FOUND\t' + pat, flush=True); return False
def back(): sh('input keyevent 4'); time.sleep(1.2)
def start(act, *extra):
    r = root('am start -W -n %s/%s.%s %s' % (P, A, act, ' '.join(extra))); time.sleep(2.5)
    print('UI\tstart ' + act + '\t' + re.sub(r'\s+', ' ', r)[:200], flush=True)
def crash():
    c = sh('logcat -d -b crash -v brief'); 
    if P in c: print('CRASH\t' + c[:3000].replace('\n', '\nCRASH\t'), flush=True)
    sh('logcat -b crash -c')
def shot(name, w=360):
    try:
        from PIL import Image
        im = Image.open(io.BytesIO(sh('screencap -p', raw=True))).convert('RGB'); im = im.resize((w, im.height * w // im.width))
        o = io.BytesIO(); im.save(o, 'JPEG', quality=55); print('SHOT\t' + name + '\t' + base64.b64encode(o.getvalue()).decode(), flush=True)
    except Exception as e: print('UI\tno shot ' + name + '\t' + repr(e), flush=True)
