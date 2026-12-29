import sys, time; sys.path.insert(0, 'tools/ui/tmp')
from ui import *
print(sh('getprop ro.product.cpu.abilist'), sh('getprop ro.build.version.sdk'))
start('LoadingActivity'); say('first start'); shot('first'); crash()
root('am force-stop ' + P)
print(root('ls /data/data/%s/shared_prefs; cat /data/data/%s/shared_prefs/default.xml' % (P, P))[:1500])
root('''sed -i "s#</map>#<boolean name=\\"firstStart\\" value=\\"false\\" /><boolean name=\\"privacyAccepted\\" value=\\"true\\" /></map>#" /data/data/%s/shared_prefs/default.xml''' % P)
for a in ['settings.SettingsActivity', 'settings.DictEditorActivity', 'settings.MyWordsActivity', 'voice_translation.VoiceTranslationActivity']:
    start(a); say(a); shot(a); crash()
    if a.endswith('SettingsActivity'):
        for i in range(4): sh('input swipe 540 1700 540 700 300'); time.sleep(1); say('settings %d' % i)
        shot('settings end')
    root('am force-stop ' + P)
