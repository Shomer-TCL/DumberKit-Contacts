"""Capture observed Contacts app rules only on disposable CI AOSP; no handset."""
import os, pathlib, re, time, hashlib, subprocess, json
import android_smoke as s
s.PACKAGE = 'com.shomer.contacts'
p = s.PACKAGE
out = pathlib.Path(os.environ['RUNNER_TEMP']) / 'contacts-profile'
assert os.environ['ANDROID_SERIAL'] == 'emulator-5554'
assert s.shell('getprop','ro.kernel.qemu') == '1'
assert s.shell('getprop','ro.build.version.sdk') == '30'
assert s.shell('getprop','ro.build.type') in ('userdebug','eng')
assert len([x for x in s.adb('devices').splitlines()[1:] if '\tdevice' in x]) == 1
s.assert_installed()
receiver = p + '/androidx.profileinstaller.ProfileInstallReceiver'
assert 'result=10' in s.shell('am','broadcast','-a','androidx.profileinstaller.action.SKIP_FILE','-n',receiver,'--es','EXTRA_SKIP_FILE_OPERATION','WRITE_SKIP_FILE')
s.hide_soft_keyboard()
s.add_mediatek_local_account_row()
s.launcher()
s.wait_until('initial list',lambda ui:s.resource(ui,'main_title'))
s.import_vcard(s.IMPORT_FILE,s.fixture_vcard(),'Aaa',s.IMPORT_COUNT,180)
s.press_dialog_button('fixture import status')
s.wait_until('fixture rows',s.shows_imported)
s.shell('am','force-stop',p)
s.set_fixture_adb_mode(0,'root')
assert s.shell('id','-u')=='0'
assert 'Success' in s.shell('cmd','package','compile','--reset',p)
paths=[f'/data/misc/profiles/cur/0/{p}/primary.prof',f'/data/misc/profiles/ref/{p}/primary.prof']
for f in paths:
    z=s.shell('sh','-c',"'if test -f " + f + "; then wc -c < " + f + "; else echo 0; fi'")
    assert z.isdigit() and int(z)==0, ('profile after reset',f,z)
s.set_fixture_adb_mode(2000,'unroot')
for iteration in range(3):
    s.shell('am','force-stop',p)
    s.shell('logcat','-c')
    s.launcher(); s.wait_until('cold first rows',s.shows_imported)
    s.walk_to('Aaa01 Imported'); s.key('DPAD_DOWN')
    s.wait_until('adjacent row',lambda ui:s.focused_contact_row(ui)=='Aaa02 Imported')
    s.key('DPAD_UP'); s.wait_until('return row',lambda ui:s.focused_contact_row(ui)=='Aaa01 Imported')
    def logs():
        return s.shell('logcat','-d','-v','raw','-s','ContactListTiming:D')
    deadline=time.monotonic()+25
    cold_log=logs()
    while time.monotonic()<deadline:
        cold_log=logs()
        if any('preview_ms=' in line and 'ready=true' in line for line in cold_log.splitlines()) and 'search_index_prewarmed=true' in cold_log.splitlines():break
        time.sleep(.2)
    cold_prewarm='search_index_prewarmed=true' in cold_log.splitlines()
    s.shell('logcat','-c')
    pid=s.shell('pidof',p); s.key('BACK')
    s.wait_until('list closed',lambda ui:not s.resource(ui,'main_title'))
    s.launcher(); s.wait_until('warm list',s.shows_imported)
    assert s.shell('pidof',p)==pid
    deadline=time.monotonic()+5
    warm_log=logs()
    while time.monotonic()<deadline:
        warm_log=logs()
        if any(re.search(r'(?:^|\s)warm=true(?:\s|$)',line) for line in warm_log.splitlines()):break
        time.sleep(.2)
    warm_seen=any(re.search(r'(?:^|\s)warm=true(?:\s|$)',line) for line in warm_log.splitlines())
    s.shell('logcat','-c')
    wanted=s.fixture_numbers(36)[1][1]
    for n,ch in enumerate(wanted,1):
        s.key(ch)
        s.wait_until('typed number prefix',lambda ui:any(x.get('text')==wanted[:n] for x in s.resource(ui,'main_search_input')))
    s.wait_until('correct number result',lambda ui:{m.group() for x in s.resource(ui,'item_contact_name') if (m:=re.match(r'Aa[ab]\d+',x.get('text','')))}=={'Aaa36'})
    search_log=logs()
    explicit_index_hit='search_index_warm=true' in search_log.splitlines()
    new_preview=any('preview_ms=' in line and 'ready=true' in line for line in search_log.splitlines())
    invalidated='provider_invalidated=true' in search_log
    cache_evidence=dict(cold_prewarm=cold_prewarm,same_pid=True,warm_reopen_marker=warm_seen,explicit_search_refresh_hit=explicit_index_hit,new_preview_during_search=new_preview,provider_invalidated=invalidated)
    print(cache_evidence,flush=True)
    with (out/'journey-timings.txt').open('a') as f:f.write(json.dumps(cache_evidence)+'\n'+cold_log+'\n'+warm_log+'\n'+search_log+'\n')
    time.sleep(5)
    saved=s.shell('am','broadcast','-a','androidx.profileinstaller.action.SAVE_PROFILE','-n',receiver)
    assert 'result=12' in saved, saved
    time.sleep(3)
    print(f'PASS: observed Contacts journey {iteration+1}',flush=True)
s.shell('am','force-stop',p)
s.set_fixture_adb_mode(0,'root')
assert s.shell('id','-u')=='0'
apk_paths=s.shell('pm','path',p).splitlines()
assert len(apk_paths)==1 and apk_paths[0].startswith('package:')
apk=apk_paths[0].split(':',1)[1]
all_rules=set()
for profile in paths:
    try:
        raw=s.shell('profman','--dump-classes-and-methods','--profile-file='+profile,'--apk='+apk)
    except subprocess.CalledProcessError:continue
    for rule in raw.splitlines():
        rule=rule.split('+',1)[0]
        if not re.fullmatch(r'(?:[HSP]+)?Lcom/shomer/contacts/[^;\s*]+;(?:->[^\s*]+)?',rule):continue
        all_rules.add(rule)
assert all_rules and any('->' in x for x in all_rules),'no app-owned observed methods'
rules='\n'.join(sorted(all_rules))+'\n'
(out/'baseline-prof.txt').write_text(rules,encoding='utf8')
(out/'capture.json').write_text(json.dumps({'source':(out/'source.sha').read_text().strip(),'capture_source':(out/'capture-source.sha').read_text().strip(),'apk_sha256':hashlib.sha256(pathlib.Path(os.environ['CONTACTS_PROFILE_CAPTURE_APK']).read_bytes()).hexdigest(),'profile_sha256':hashlib.sha256(rules.encode()).hexdigest(),'rules':len(all_rules),'methods':sum('->' in x for x in all_rules),'device':'disposable AOSP API30 x86_64','journeys':'cold list, D-pad, same-PID reopen, number search x3; cache observations in journey-timings.txt'},indent=2))
s.set_fixture_adb_mode(2000,'unroot')
