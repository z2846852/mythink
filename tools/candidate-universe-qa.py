"""Temporary v239 -> candidate device smoke test. CI-only empty AVD; all data synthetic."""
import base64
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

P = 'com.z2846852.mysoul'
OUT = Path('qa-evidence')
A = os.environ.get('ANDROID_SERIAL', 'emulator-5554')
CHECKS = []

def adb(*args, data=None, timeout=80):
    return subprocess.run(['adb','-s',A,*args], input=data, capture_output=True, check=True, timeout=timeout).stdout
def sh(s):
    return adb('shell',s).decode('utf-8','replace').strip()
def put_local(path,data):
    encoded=base64.b64encode(data).decode()
    sh("run-as %s sh -c 'mkdir -p %s; printf %%s %s | base64 -d > %s'"%(P,path.rsplit('/',1)[0],encoded,path))
    assert adb('exec-out','run-as',P,'cat',path)==data
def check(name, success=True):
    assert success, name
    CHECKS.append(name); print('PASS:',name,flush=True)
def capture(name):
    (OUT/(name+'.png')).write_bytes(adb('exec-out','screencap','-p'))
def xml():
    sh('uiautomator dump --compressed /data/local/tmp/mt-qa.xml')
    return ET.fromstring(adb('exec-out','cat','/data/local/tmp/mt-qa.xml').strip())
def values(root):
    return [v.strip() for n in root.iter('node') for v in (n.get('text',''),n.get('content-desc','')) if v.strip()]
def anylike(r,arr):
    return any(t in s for t in arr for s in values(r))
def exact(r,s):
    return any(n.get('text')==s or n.get('content-desc')==s for n in r.iter('node'))
def nav(r):
    return all(any(n.get('content-desc')==x and n.get('clickable')=='true' for n in r.iter('node')) for x in ['日记','相册','图谱'])
def wait(test,sec=30):
    until=time.monotonic()+sec
    last=None
    while time.monotonic()<until:
        try:
            last=xml()
            if test(last): return last
        except (ET.ParseError,subprocess.SubprocessError): pass
        time.sleep(.3)
    raise AssertionError('UI target missing. Last visible labels: '+str(values(last)[:50] if last is not None else []))
def tap(label,partial=False):
    def candidates(r):
        nodes=list(r.iter('node'))
        ds=[n for n in nodes if any((label in v if partial else label==v) for v in (n.get('content-desc',''),n.get('text','')))]
        return sorted(ds,key=lambda n:(n.get('clickable')!='true',n.get('content-desc')!=label))
    nodes=candidates(wait(lambda r:bool(candidates(r))))
    nums=list(map(int,re.findall(r'\d+',nodes[0].get('bounds',''))))
    assert len(nums)==4, nodes[0].attrib
    sh('input tap %d %d'%((nums[0]+nums[2])//2,(nums[1]+nums[3])//2))
def cpu_start():
    sh('am start -W -n '+P+'/.MainActivity')
def foreground():
    return sh('dumpsys activity activities | grep -E "mResumedActivity|topResumedActivity"')
def stop():
    sh('am force-stop '+P)
def offline():
    sh('cmd connectivity airplane-mode enable'); sh('svc wifi disable'); sh('svc data disable')
    assert sh('settings get global airplane_mode_on')=='1'
def selected_entry(value):
    stop()
    put_local('shared_prefs/think_last_tab.xml', ("""<?xml version="1.0" encoding="utf-8" standalone="yes"?><map><string name="entry">"""+value+"</string></map>").encode())
def install(p,replace=False):
    args=['install']+(['-r'] if replace else [])+[str(p)]
    assert b'Success' in adb(*args,timeout=180)
def actual_check():
    assert os.environ.get('GITHUB_ACTIONS')=='true' and os.environ.get('GITHUB_REPOSITORY')=='z2846852/mythink'
    assert os.environ.get('GITHUB_REF')=='refs/heads/qa/mythink-universe-v240-20261225'
    assert A.startswith('emulator-') and sh('getprop ro.kernel.qemu')=='1'
    assert not sh('pm list packages '+P), 'Refuse to touch a pre-existing app'
    OUT.mkdir(exist_ok=True)
    old,new=map(Path,sys.argv[1:])
    manifest=ET.parse('next/app/src/main/AndroidManifest.xml').getroot()
    android_name='{http://schemas.android.com/apk/res/android}name'
    listed={n.get(android_name) for n in manifest.findall('.//activity')+manifest.findall('.//service')}
    forbidden={'.AlbumIngestActivity','.StorageInventoryActivity','.AlbumIngestJob','.AlbumIngestService'}
    check('retired backup UI and transfer components absent; viewer activities retained',
          not listed.intersection(forbidden) and {'.GalleryActivity','.ComputerAlbumActivity'}<=listed)
    perms={str(n.get(android_name)).removeprefix('android.permission.') for n in manifest.findall('uses-permission')}
    check('no backup-only job/wakelock/FGS permissions in app manifest',
          not perms.intersection({'RUN_USER_INITIATED_JOBS','FOREGROUND_SERVICE','FOREGROUND_SERVICE_DATA_SYNC','WAKE_LOCK'}))
    offline()
    install(old)
    # Synthetic real v239 persistence format, including a pending edit, AI text and jot.
    def book(name,tag):
        prefix='【卷｜验收年份】\n【日记｜20261224｜'+tag+'】\n'
        base=prefix+('Synthetic local record\n' if name=='杂记' else 'Synthetic AI draft, not an author assertion\n')
        return dict(name=name,sha='a'*40,baseline=base,draft=base+('pending local edit\n' if name=='杂记' else ''))
    state=dict(books=[book('杂记','验收原话'),book('AI日记','验收派生')],trash=[],jots=[dict(id='11111111-1111-4111-8111-111111111111',date='2026-12-24',created=1798070400000,text='synthetic unsent jot',filed=False,synced=False,targets=[])])
    path='files/diary-v1/state-v2.json'
    data=json.dumps(state,ensure_ascii=False).encode()
    put_local(path,data)
    put_local('shared_prefs/soul.xml',b'<?xml version="1.0" encoding="utf-8" standalone="yes"?><map><boolean name="diary_notification_requested" value="true" /></map>')
    selected_entry('main:0')
    cpu_start()
    prior=wait(lambda r:exact(r,'稍后') or anylike(r,['验收原话']))
    if exact(prior,'稍后'): tap('稍后')  # v239 may offer monthly review on its first run
    wait(lambda r:anylike(r,['验收原话']) and anylike(r,['验收派生']))
    capture('00-v239-timeline')
    check('v239 actually renders both real-format synthetic diary sources before upgrade')
    selected_entry('main:7')
    identity=sh('cmd package list packages -U '+P)
    sig_pre = sh('dumpsys package '+P+' | grep versionCode= | head -1')
    assert 'versionCode=239' in sig_pre
    install(new,True)
    check('same installed package UID and debug-signing upgrade, no uninstall',identity==sh('cmd package list packages -U '+P) and 'versionCode=240' in sh('dumpsys package '+P+' | grep versionCode= | head -1'))
    pkg=sh('dumpsys package '+P)
    requested=re.search(r'(?ms)^ {4}requested permissions:\s*\n(.*?)(?=^ {0,4}\S)',pkg)
    assert requested, 'Cannot inspect effective installed permissions'
    names=re.findall(r'android\.permission\.[A-Z0-9_]+',requested.group(1))
    (OUT/'installed-permissions.txt').write_text('\n'.join(sorted(set(names))))
    check('installed APK does not request background transfer jobs or data-sync FGS privileges',
          not set(names).intersection({'android.permission.RUN_USER_INITIATED_JOBS','android.permission.FOREGROUND_SERVICE_DATA_SYNC'}))
    cpu_start()
    surface=wait(nav)
    check('old TXT tab opens a real main surface offline, no TXT or backup tab',not any(exact(surface,s) for s in ['备份','TXT','福利清单']))
    capture('01-upgraded-home')
    for key in ['album_backup','main:5','main:6','main:0']:
        selected_entry(key); cpu_start()
        r=wait(lambda x:nav(x) or any(n.get('class')=='android.webkit.WebView' for n in x.iter('node')))
        check('legacy saved route '+key+' stays usable, no retiree Activity','AlbumIngestActivity' not in foreground() and not exact(r,'TXT') and not exact(r,'备份'))
    # Unambiguous new diary navigation; toolbar labels are not guessed during test.
    selected_entry('main:2');cpu_start(); r=wait(nav)
    capture('02-diary-shelf')
    tap('时间线')
    timeline=wait(lambda r:anylike(r,['验收原话']) and anylike(r,['验收派生']))
    capture('03-diary-timeline')
    tap('验收原话',partial=True)
    entry=wait(lambda r:anylike(r,['Synthetic local record','pending local edit']))
    check('timeline opens source record in read mode, not editor',not any(n.get('class')=='android.widget.EditText' and n.get('focused')=='true' for n in entry.iter('node')))
    capture('04-diary-read')
    sh('input keyevent 4')
    wait(lambda r:nav(r) and anylike(r,['验收原话','时间线']))
    tap('验收派生',partial=True)
    ai_entry=wait(lambda r:anylike(r,['Synthetic AI draft, not an author assertion']))
    check('derived source can be read separately; original-only text is not attributed to AI',
          not anylike(ai_entry,['Synthetic local record','pending local edit']))
    sh('input keyevent 4');wait(nav)
    tap('相册')
    album=wait(lambda r:nav(r) and 'GalleryActivity' in foreground())
    check('album opens before asking for media access; no backup CTA',not exact(album,'备份') and not anylike(album,['My Todo']))
    capture('05-album-empty')
    tap('电脑相册，切换来源')
    computer=wait(lambda r:nav(r) and 'ComputerAlbumActivity' in foreground())
    check('unpaired computer album says it needs a connection; no transfer, no fake collection',
          anylike(computer,['扫码','连接']) and not exact(computer,'备份'))
    capture('05b-album-computer')
    tap('图谱')
    graph=wait(lambda r:any(n.get('class')=='android.webkit.WebView' for n in r.iter('node')) or anylike(r,['全量星图','关系图','生活图谱']))
    capture('06-graph')
    check('real graph entry reachable offline from album')
    stop();cpu_start();wait(lambda r:nav(r) or any(n.get('class')=='android.webkit.WebView' for n in r.iter('node')))
    retained=adb('exec-out','run-as',P,'cat',path)
    check('original draft, AI record, pending edit and unsent jot byte-identical after navigation and restart',retained==data)
    print('Synthetic store SHA-256',hashlib.sha256(retained).hexdigest())
    check('airplane mode stayed active',sh('settings get global airplane_mode_on')=='1')
    # Fresh install path simulated only on this disposable CI-owned AVD.
    assert sh('pm clear '+P)=='Success'
    cpu_start();fresh=wait(nav)
    check('fresh offline start accessible without a forced notification/settings gate',not anylike(fresh,['首页没能打开']))
    capture('07-fresh-offline')
    tap('记一笔')
    wait(lambda r:exact(r,'保存碎碎念'))
    fields=[n for n in xml().iter('node') if n.get('class')=='android.widget.EditText' and n.get('enabled')=='true']
    assert len(fields)==2, 'new jot editor must have a date and body field'
    bounds=list(map(int,re.findall(r'\d+',fields[1].get('bounds',''))))
    sh('input tap %d %d'%((bounds[0]+bounds[2])//2,(bounds[1]+bounds[3])//2))
    sh('input text QA-CANDIDATE-OFFLINE-JOT')
    # Dismiss the keyboard only if the editor actually opened it.
    if 'mInputShown=true' in sh('dumpsys input_method'):
        sh('input keyevent 4')
    tap('保存碎碎念')
    wait(lambda r:anylike(r,['本机已保存']) and anylike(r,['QA-CANDIDATE-OFFLINE-JOT']))
    if not exact(xml(),'关闭'): sh('input keyevent 4')
    else: tap('关闭')
    wait(nav);tap('时间线')
    jot=wait(lambda r:anylike(r,['QA-CANDIDATE-OFFLINE-JOT']))
    capture('08-created-offline-jot')
    saved=json.loads(adb('exec-out','run-as',P,'cat',path))
    matching=[x for x in saved['jots'] if x['text']=='QA-CANDIDATE-OFFLINE-JOT']
    check('write the first jot fully offline; it is visible in the diary timeline and unsent',
          len(matching)==1 and not matching[0].get('synced'))

if __name__=='__main__':
    try:
        actual_check()
    except Exception:
        if OUT.exists():
            capture('failure-last-screen')
            try:(OUT/'failure-ui.xml').write_text(ET.tostring(xml(),encoding='unicode'))
            except Exception:pass
        raise
    finally:
        if OUT.exists():(OUT/'checks.json').write_text(json.dumps(CHECKS,ensure_ascii=False,indent=2))
