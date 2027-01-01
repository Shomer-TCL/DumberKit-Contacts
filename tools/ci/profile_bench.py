"""Directional Contacts A/B on a wiped Android 11 emulator, never a handset."""
import os, pathlib, re, time, json, hashlib, statistics, zipfile, shutil
import android_smoke as s
s.PACKAGE = p = 'com.shomer.contacts'
assert os.environ['ANDROID_SERIAL']=='emulator-5554'
assert s.shell('getprop','ro.kernel.qemu')=='1'
assert s.shell('getprop','ro.build.version.sdk')=='30'
assert s.shell('getprop','ro.build.type') in ('userdebug','eng')
root=pathlib.Path(os.environ['QA_INPUTS'])
out=pathlib.Path(os.environ['RUNNER_TEMP'])/'contacts-profile-bench';out.mkdir(exist_ok=True)
apks={'base':root/'old.apk','candidate':root/'release-test.apk'}
expected=dict((line.split()[1],line.split()[0]) for line in (root/'SHA256SUMS').read_text().splitlines())
for k,a in apks.items():
    assert hashlib.sha256(a.read_bytes()).hexdigest()==expected[a.name]
    d=out/k;d.mkdir(exist_ok=True);shutil.copyfile(a,d/'base.apk')
    with zipfile.ZipFile(a) as z, zipfile.ZipFile(d/'base.dm','w',zipfile.ZIP_DEFLATED) as dm:
        for ext in ('prof','profm'):
            asset=z.read('assets/dexopt/baseline.'+ext);assert asset
            dm.writestr('primary.'+ext,asset)
    with zipfile.ZipFile(d/'base.dm') as dmf:assert set(dmf.namelist())=={'primary.prof','primary.profm'}
s.shell('svc','data','disable');s.shell('svc','wifi','disable')
s.hide_soft_keyboard();s.shell('wm','size','240x320');s.shell('wm','density','120')
assert s.imported_count('Aaa')==0,'not a fresh fixture'
s.adb('install','-g',str(apks['base']));s.add_mediatek_local_account_row();s.launcher()
s.wait_until('initial list',lambda ui:s.resource(ui,'main_title'))
s.import_vcard(s.IMPORT_FILE,s.fixture_vcard(),'Aaa',s.IMPORT_COUNT,180)
s.press_dialog_button('seed import status');s.wait_until('seed rows',s.shows_imported)
s.adb('uninstall',p)
assert s.imported_count('Aaa')==s.IMPORT_COUNT,'fixture not retained'

def status():
    lines=s.shell('dumpsys','package','dexopt').splitlines()
    i=next(i for i,l in enumerate(lines) if l.strip()==f'[{p}]')
    result='\n'.join(lines[i:i+4])
    return result

def launch():
    found=s.shell('cmd','package','resolve-activity','--brief','-a','android.intent.action.MAIN','-c','android.intent.category.LAUNCHER',p)
    component=next(l.strip() for l in found.splitlines() if l.strip().startswith(p+'/'))
    start=time.monotonic_ns()
    output=s.shell('am','start','-W','-a','android.intent.action.MAIN','-c','android.intent.category.LAUNCHER','-n',component)
    assert 'Status: ok' in output,output
    elapsed=re.search(r'^TotalTime:\s*(\d+)',output,re.M)
    assert elapsed,output
    s.wait_until('actual first list rows',s.shows_imported)
    return int(elapsed.group(1)),(time.monotonic_ns()-start)//1_000_000

def timing_logs():return s.shell('logcat','-d','-v','raw','-s','ContactListTiming:D')
def observe(test,seconds):
    until=time.monotonic()+seconds
    while True:
        log=timing_logs()
        if test(log) or time.monotonic()>=until:return log
        time.sleep(.2)
def first_rows(log):
    found=re.findall(r'first_rows_ms=(\d+)',log)
    return int(found[-1]) if found else None
def warm_marker(log):
    return any(re.search(r'(?:^|\s)warm=true(?:\s|$)',line) for line in log.splitlines())
def pss():
    mem=s.shell('dumpsys','meminfo',p)
    m=re.search(r'TOTAL PSS:\s*(\d+)',mem) or re.search(r'^\s*TOTAL\s+(\d+)',mem,re.M)
    assert m,mem
    return int(m.group(1))

results=[]
schedule=[('apk-only',0,['base','candidate','candidate','base'])]
schedule += [('install-dm',n,['base','candidate','candidate','base'] if n%2==0 else ['candidate','base','base','candidate']) for n in range(3)]
for mode,block,arms in schedule:
    for arm in arms:
        assert s.imported_count('Aaa')==s.IMPORT_COUNT
        a=out/arm/'base.apk'
        if mode=='install-dm': s.adb('install-multiple','-g',str(a),str(a.with_suffix('.dm')))
        else:s.adb('install','-g',str(a))
        pre=status()
        if mode=='install-dm': assert 'status=speed-profile' in pre and 'reason=install-dm' in pre,pre
        s.shell('logcat','-c')
        cold,ready=launch()
        if mode=='apk-only':
            results.append(dict(mode=mode,block=block,arm=arm,cold_total_ms=cold,cold_ready_wall_ms=ready,pre_dexopt=pre))
        else:
            clog=observe(lambda x:'search_index_prewarmed=true' in x.splitlines(),25)
            cold_rows=first_rows(clog)
            s.walk_to('Aaa01 Imported');pid=s.shell('pidof',p);assert pid
            s.key('BACK');s.wait_until('list closed',lambda ui:not s.resource(ui,'main_title'))
            assert s.shell('pidof',p)==pid
            s.shell('logcat','-c');warm,warm_ready=launch()
            wlog=observe(warm_marker,5)
            assert s.shell('pidof',p)==pid
            wanted=s.fixture_numbers(36)[1][1]
            for i,ch in enumerate(wanted[:-1],1):
                s.key(ch);s.wait_until('prefix',lambda ui:any(x.get('text')==wanted[:i] for x in s.resource(ui,'main_search_input')))
            t=time.monotonic_ns();s.key(wanted[-1]);s.wait_until('exact search result',lambda ui:any(x.get('text')==wanted for x in s.resource(ui,'main_search_input')) and {m.group() for x in s.resource(ui,'item_contact_name') if (m:=re.match(r'Aa[ab]\d+',x.get('text','')))}=={'Aaa36'})
            search_ui_ms=(time.monotonic_ns()-t)//1_000_000
            slog=timing_logs()
            time.sleep(1);mem=pss();post=status()
            results.append(dict(mode=mode,block=block,arm=arm,cold_total_ms=cold,cold_ready_wall_ms=ready,cold_rows_ms=cold_rows,warm_total_ms=warm,warm_ready_wall_ms=warm_ready,warm_rows_ms=first_rows(wlog),search_ui_poll_ms=search_ui_ms,pss_kib=mem,pre_dexopt=pre,post_dexopt=post,cold_prewarm='search_index_prewarmed=true' in clog.splitlines(),warm_reopen=warm_marker(wlog),search_result_verified=True,logs=clog+'\n'+wlog+'\n'+slog))
        print({k:v for k,v in results[-1].items() if k!='logs'},flush=True)
        (out/'trials.json').write_text(json.dumps(results,indent=2))
        s.adb('uninstall',p)
        assert s.imported_count('Aaa')==s.IMPORT_COUNT
        time.sleep(2)
summary={}
for mode,n in [('apk-only',2),('install-dm',6)]:
    for arm in ('base','candidate'):
        rows=[x for x in results if x['mode']==mode and x['arm']==arm];assert len(rows)==n
        summary[mode+'/'+arm]={}
        for key in ('cold_total_ms','cold_ready_wall_ms','cold_rows_ms','warm_total_ms','warm_ready_wall_ms','warm_rows_ms','search_ui_poll_ms','pss_kib'):
            values=sorted(x[key] for x in rows if x.get(key) is not None)
            if values:summary[mode+'/'+arm][key]=dict(median=statistics.median(values),minimum=values[0],maximum=values[-1],n=len(values),values=values)
for arm in ('base','candidate'):
    rows=[x for x in results if x['mode']=='install-dm' and x['arm']==arm]
    assert all(x['cold_prewarm'] and x['warm_reopen'] for x in rows),f'cache evidence unmatched in {arm}; do not claim equivalent warm performance'
natural_filters={arm:{tuple(re.findall(r'(?:status|reason)=([^\]\s]+)',r['pre_dexopt'])) for r in results if r['arm']==arm and r['mode']=='apk-only'} for arm in ('base','candidate')}
assert natural_filters['base']==natural_filters['candidate'],natural_filters
(out/'summary.json').write_text(json.dumps(summary,indent=2))
print('Directional emulator medians:',summary,flush=True)
for arm in apks:
    shutil.rmtree(out/arm)
