# Text outline of Android layouts (what each screen contains, sizes, labels) plus checks: tap targets < 48dp,
# hard-coded text, text sizes in dp. Usage: python3 tools/ui/layout_outline.py app/src/main/res/layout/fragment_walkie_talkie.xml ...
# (0dp in a ConstraintLayout means "fill between constraints" and is reported but is not a problem.)
import sys,re,xml.etree.ElementTree as ET
A='{http://schemas.android.com/apk/res/android}'
STR={}
for f in [__import__('os').path.join(__import__('os').path.dirname(__file__),'..','..','app','src','main','res','values-ja/strings.xml'),__import__('os').path.join(__import__('os').path.dirname(__file__),'..','..','app','src','main','res','values/strings.xml')]:
    for e in ET.parse(f).getroot().iter('string'): STR.setdefault(e.get('name'),(e.text or ''))
issues=[]
def val(v):
    if v and v.startswith('@string/'): return STR.get(v[8:],v)
    return v
def dp(v):
    m=re.match(r'(\d+(?:\.\d+)?)dp$',v or ''); return float(m.group(1)) if m else None
CLICK=('Button','ImageButton','FloatingActionButton','ButtonMic','ButtonKeyboard','ButtonSound','ButtonSearch','MaterialButton','DeactivableButton','Switch','SwitchMaterial','CheckBox','RadioButton')
def walk(e,d,f):
    tag=e.tag.split('.')[-1]; g=lambda k:e.get(A+k)
    w,h=g('layout_width'),g('layout_height'); idv=(g('id') or '').replace('@+id/','')
    text=val(g('text')); hint=val(g('hint')); cd=val(g('contentDescription'))
    lab=text or hint or ''
    line='  '*d+f'[{tag}{" #"+idv if idv else ""}] {w}x{h}'+(f' "{lab[:24]}"' if lab else '')+(f' (desc:{cd[:18]})' if cd else '')
    print(line)
    if any(tag.endswith(c) for c in CLICK) or g('clickable')=='true':
        for k,v in (('w',w),('h',h)):
            x=dp(v)
            if x is not None and x<48: issues.append(f'{f}: {tag} #{idv} {k}={v} < 48dp tap target')
    t=g('text')
    if t and not t.startswith('@') and re.search(r'[A-Za-zぁ-んァ-ン一-龯]{2,}',t): issues.append(f'{f}: hard-coded text "{t}" in {tag} #{idv}')
    ts=g('textSize')
    if ts and ts.endswith('dp'): issues.append(f'{f}: textSize {ts} in dp ({tag} #{idv})')
    for c in e: walk(c,d+1,f)
for f in sys.argv[1:]:
    print('=== '+f.split('/')[-1]); walk(ET.parse(f).getroot(),0,f.split('/')[-1])
print('\n--- issues'); [print(i) for i in issues] or print('none')
