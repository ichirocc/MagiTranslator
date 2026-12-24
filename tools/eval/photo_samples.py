# 作り物の介護記録の画面（名前も内容も架空）と、正しい読む順番・文を作る。画像の文字読み取りの試験用。
# 使い方: python3 tools/eval/photo_samples.py 出力フォルダー  （Pillow・numpy・IPA ゴシックが要る）
import os,sys,json,unicodedata,numpy as np
from PIL import Image,ImageDraw,ImageFont,ImageFilter
O=sys.argv[1].rstrip('/')+'/';os.makedirs(O,exist_ok=True)
F=lambda s:ImageFont.truetype('/usr/share/fonts/opentype/ipafont-gothic/ipag.ttf',s)
S=17;LH=20
def w(c):return 1 if unicodedata.east_asian_width(c) in'NaH' else 2
def wrap(t,cols):  # 禁則なし：「。」も次の行の頭に落ちる
    out=[]
    for p in t.split('\n'):
        l='';n=0
        for c in p:
            if n+w(c)>cols:out.append(l);l='';n=0
            l+=c;n+=w(c)
        out.append(l)
    return out
class Page:
    def __init__(s,W,H,bg):
        s.im=Image.new('RGB',(W,H),bg);s.d=ImageDraw.Draw(s.im);s.cells=[]
    def box(s,x,y,W,H,fill='white',line=(120,130,170)):s.d.rectangle([x,y,x+W,y+H],fill=fill,outline=line)
    def raw(s,x,y,t,size=S,fill='black'):s.d.text((x,y),t,font=F(size),fill=fill)
    def cell(s,row,col,x,y,W,H,t,fill='black',keep=(),frame=True,joined=True):
        if frame:s.box(x,y,W,H)
        ls=wrap(t,int((W-6)//(S/2)));n=0;clip=None
        layer=Image.new('RGB',(W-2,H-2),'white') if frame else None
        for i,l in enumerate(ls):
            top=3+i*LH
            if frame:
                ImageDraw.Draw(layer).text((3,top),l,font=F(S),fill=fill)
                if top+S<=H-2:n+=1
                elif top<H-2:clip=l
            else:s.raw(x+3,y+top,l,fill=fill);n+=1
        if frame:s.im.paste(layer,(x+1,y+1))
        vis=ls[:n]
        # 折り返しだけをつなぐ（元の改行は残す）
        full='';left=''.join(vis)
        for c in t:
            if c=='\n':
                if left:full+=c
                continue
            if not left:break
            full+=c;left=left[1:]
        full=full.rstrip('\n')
        for k in keep:assert k in full,(k,full)
        s.cells.append(dict(order=len(s.cells)+1,row=row,column=col,lines=vis,text=full,cut_line=clip,must_keep=list(keep)))
    def save(s,name,seed,tilt):
        s.im.save(O+name+'_clean.png')
        photo(s.im,seed,tilt).save(O+name+'_photo.jpg',quality=88)
        json.dump(dict(image=[name+'_clean.png',name+'_photo.jpg'],note='架空の記録。表の題と列の見出しは cells に入れていない。order は正しい読む順番。lines は画面の行、text は折り返しをつないだ文、cut_line は枠で切れて一部だけ見える行（読めなくてよい。訳に混ぜない）、must_keep は落としたり変えたりしてはいけない所',cells=s.cells),open(O+name+'_truth.json','w'),ensure_ascii=False,indent=1)
def photo(im,seed,tilt):
    r=np.random.default_rng(seed);k=2
    im=im.resize((im.width*k,im.height*k),Image.BICUBIC);W,H=im.size
    a=np.asarray(im).astype(float);y,x=np.mgrid[0:H,0:W]
    a*=(1+.07*np.sin(2*np.pi*y/4.3+x/260)+.04*np.sin(2*np.pi*x/5.1+y/310))[...,None]
    im=Image.fromarray(a.clip(0,255).astype('uint8'))
    m=70;q=[(0,tilt*W),(W,0),(W-.02*W,H),(.025*W,H+tilt*W*.6)]
    q=[(a+m,b+m) for a,b in q];CW,CH=W+2*m,int(H+2*m+tilt*W)
    A=[];B=[]
    for (X,Y),(u,v) in zip(q,[(0,0),(W,0),(W,H),(0,H)]):
        A+=[[X,Y,1,0,0,0,-u*X,-u*Y],[0,0,0,X,Y,1,-v*X,-v*Y]];B+=[u,v]
    im=im.transform((CW,CH),Image.PERSPECTIVE,np.linalg.solve(np.array(A,float),B),Image.BICUBIC,fillcolor=(38,36,38))
    im=im.filter(ImageFilter.GaussianBlur(1.1));a=np.asarray(im).astype(float);y,x=np.mgrid[0:CH,0:CW]
    fade=(np.clip(y/CH-.6,0,1)*.9)[...,None];a=a*(1-fade)+205*fade          # 下ほど薄い
    a*=(1-.32*((x/CW-.45)**2+(y/CH-.4)**2)*2)[...,None]*np.array([.93,.96,1.0]) # 周りが暗い
    return Image.fromarray((a+r.normal(0,5,a.shape)).clip(0,255).astype('uint8'))
RED=(200,30,45);OR=(214,92,40)
# ---- A: ケース履歴の形
p=Page(1180,1010,(226,222,214));p.box(0,0,1180,34,(70,120,215));p.raw(420,8,'見本苑（作り物の画面）')
X=[8,118,238,358,552,960,1118];Wd=[110,120,120,194,408,158,54]
p.box(8,42,1164,24,OR);p.raw(480,45,'日々の暮らしの記録')
for h,x,W in zip(['記録日','実日時','生活リズム','データ','その時の様子','記録者','日報'],X,Wd):p.box(x,66,W,24,OR);p.raw(x+W//2-len(h)*8,69,h)
y=90
def row(H,day,time,kind,data,text,who,red=False,keep=()):
    global y
    r=f'{day} {time}'
    for x,W in zip(X,Wd):p.box(x,y,W,H)
    p.cell(r,'記録日',X[0],y,110,H,'R 8/'+day,frame=False)
    p.cell(r,'実日時',X[1]+10,y,100,H,day+'\n'+time,frame=False,keep=(time,));p.box(X[1]+14,y+50,18,18)
    p.cell(r,'生活リズム',X[2],y,120,H,kind,frame=False)
    if data:
        yy=y+3
        for lab,val,unit in data:
            p.raw(X[3]+4,yy,lab);bx=X[3]+92
            p.box(bx,yy-1,58,20);p.raw(bx+56-len(val)*8.5,yy+1,val);p.raw(bx+60,yy,unit)
            p.cells.append(dict(order=len(p.cells)+1,row=r,column='データ',lines=[lab+val+unit],text=f'{lab} {val} {unit}'.replace('  ',' ').strip() if val else f'{lab}（空欄）',cut_line=None,must_keep=[val] if val else []));yy+=22
        tx=X[4]
    else:tx=X[3]
    p.box(tx,y,16,H,(235,215,70));p.cell(r,'その時の様子',tx+16,y,X[5]-tx-16,H,text,fill=RED if red else 'black',keep=keep)
    p.cell(r,'記録者',X[5],y,158,H,who,frame=False);p.box(X[6]+18,y+30,18,18,line=RED);y+=H
V=lambda t='',b='',s='',m='':[('体温',t,'℃'),('血圧',b,'mmHg'),('SpO2',s,'%'),('脈拍',m,'回/分'),('呼吸','','回/分')]
row(118,'3/ 4','09:20','健康状態',V('37.9','138/84','91','88'),'起床時から顔が赤く、検温する。右37.9、左38.1。ﾅｰｽへ報告し、2点ｸｰﾘﾝｸﾞを始める。水分は150ml飲まれた。','900001\n見本 花子',keep=('右37.9','左38.1','2点','150ml'))
row(118,'3/ 4','13:40','健康状態',V('36.8','','95',''),'解熱しているため冷却を中止する。痰がらみなし、吸引は行わず。明日の入浴は中止とし、清拭に変更する。','900002\n試験 太郎',True,('中止','吸引は行わず','清拭'))
row(84,'3/ 5','08:00','申し送り',None,'申し送り\n・パッドは夜間のみLサイズ、日中はMサイズ\n・左足のｶﾞｰｾﾞは、NSの指示があるまではがさないでください','n.mihon\n見本 花子',keep=('夜間のみLサイズ','日中はMサイズ','左足','はがさないで'))
row(104,'3/ 6','18:10','食事（夕）',[('主食','3/10',''),('副食','5/10',''),('飲み物','120',''),('汁','0/10','')],'声かけで目を開けられるが、すぐに眠ってしまわれる。むせはなかったが、飲み込みに時間がかかるため、半分ほどで終わりにした。','900003\nﾈﾊﾟｰﾙ\nﾐﾎﾝ',keep=('むせはなかった','半分ほど'))
row(76,'3/ 7','14:15','入浴',None,'見本cwと2人介助で入浴する。右ひじに2cmほどの内出血を見つけ、NSに見てもらう。痛みの訴えはない。本人は「どこでぶつけたか覚えてないよ」と話される。家族にはKP1の方へ電話で伝え、様子を見ることで了承をいただいた。次の入浴のときにもう一度確認し、広がっていればすぐに報告する。色の変化も合わせて記録に残し、朝の会議で全員に伝えることにする。','900001\n見本 花子',keep=('右ひじに2cm','痛みの訴えはない'))
row(84,'3/ 8','20:30','服薬',None,'便秘3日目のため、下剤12滴を内服していただく。血圧の薬は、上が98だったので、NSに確認して今夜は服用せず。','900002\n試験 太郎',keep=('3日目','12滴','98','今夜は服用せず'))
row(118,'3/ 9','10:00','健康状態',V('36.5','121/76','97','70'),'予防接種の前の検温。体調の変化なし。午後に接種の予定。','900004\n架空 一郎',True,('変化なし',))
row(84,'3/10','15:00','外出する',None,'近くの公園へ梅を見に出かけられる。「きれいだねえ、来年も来たいよ」と笑顔で話される。','900003\nﾈﾊﾟｰﾙ\nﾐﾎﾝ',keep=('来年も来たい',))
p.im=p.im.crop((0,0,1180,y+20));p.save('A_case_history',1,.035)
# ---- B: 利用者の動きの形
p=Page(1080,900,(214,216,214));p.box(180,8,880,26,(60,125,225));p.raw(560,12,'利用者の動き')
for i in range(4):p.box(0,60+i*170,150,170,(232,234,226))
p.box(0,34,150,26,(232,210,60));p.raw(10,38,'備考')
for h,x,W in(('利用者名',180,170),('時間',350,100),('内容',450,610)):p.box(x,34,W,26,(90,150,235));p.raw(x+W//2-len(h)*8,38,h)
y=60
def b(name,items):
    global y
    y0=y
    for n,(t,txt,keep) in enumerate(items):
        H=len(wrap(txt,int(604//8.5)))*LH+8
        p.box(180,y,170,H,line='white');p.box(350,y,100,H)
        if n==0:p.cell(name,'利用者名',180,y,170,H,name,frame=False)
        p.cell(name+' '+t,'時間',370,y,80,H,t,frame=False,keep=(t,))
        p.cell(name+' '+t,'内容',450,y,610,H,txt,keep=keep);y+=H
    p.d.rectangle([180,y0,350,y],outline=(40,50,90))
b('見本 梅子',[('11:30','病院からの連絡。\n熱は下がり、点滴は昨日で終わっている。家族は手術を希望されていない。\n食事は4～8割で日によって差があるため、続けて食べられるようになれば退院の見込み。',('手術を希望されていない','4～8割')),])
b('架空 松子',[
('09:30','弟さんとお孫さんが面会に来てくださる。15分ほどで帰られる。\n面会のあと「りんごをもらったで、みんなで食べて。」と袋を渡される。いただけないことを伝えると「そんなこと言わんで、1個だけでも持ってって。」と言われる。りんごは8個あり、本人の部屋の棚に置いてある。',('15分','いただけない','1個だけ','8個')),
('16:45','職員を呼ばれ「娘が来たら教えて。これを返すで。」と封筒を見せられる。「お預かりしましょうか」と聞くと「いい、自分で渡すで。今日来なんだら、あしたでいい」と言われる。封筒の中は見ていない。',('自分で渡す','中は見ていない')),
('18:20','夕食後の薬をお持ちすると「それはもう飲んだよ」と言われる。記録を見ると、まだ飲まれていない。説明したが「今は飲まん。寝る前にする」とのことで、この時間は服用せず。NSに報告し、21時にもう一度声をかけることになった。',('まだ飲まれていない','この時間は服用せず','21時')),
('21:05','もう一度声をかけると、すぐに飲んでくださる。むせなし。「さっきは悪かったね」と話され、休まれる。',('むせなし',))])
p.im=p.im.crop((0,0,1080,y+20));p.save('B_resident_log',2,.02)
for n in'A_case_history','B_resident_log':
    j=json.load(open(O+n+'_truth.json'));c=j['cells'];print(n,len(c),'cells',sum(len(z['must_keep'])for z in c),'keep','cut:',[z['cut_line'] for z in c if z['cut_line']],'行頭の。、:',sum(l[:1]in'。、' and l!='' for z in c for l in z['lines']))
