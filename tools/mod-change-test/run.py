#!/usr/bin/env python3
"""Exercise only Mod APIs in an isolated, running 26.2/26.3 development client."""
import argparse, importlib.util, json, time, uuid
from pathlib import Path
ROOT=Path(__file__).resolve().parents[2]
spec=importlib.util.spec_from_file_location('minectl',ROOT/'cli/minectl.py');cli=importlib.util.module_from_spec(spec);spec.loader.exec_module(cli)
p=argparse.ArgumentParser();p.add_argument('--version',default='26.2');p.add_argument('--port',type=int,default=25589);p.add_argument('--part',default='all');args=p.parse_args()
GAME=ROOT/f'run-mod-change-{args.version}';CONFIG=GAME/'config';OUT=ROOT/'docs/mod-change-test'/args.version;OUT.mkdir(parents=True,exist_ok=True)
checks=[]
def record(name,**data):
    checks.append(dict(check=name,**data));(OUT/('results.json' if args.part=='all' else 'results-'+args.part+'.json')).write_text(json.dumps(checks,ensure_ascii=False,indent=2));print('PASS',name,flush=True)
def response(command,**values):return cli.exchange(dict(id=uuid.uuid4().hex,command=command,**values),args.port,20)
def call(command,**values):
    r=response(command,**values);assert r['ok'],r;return r['result']
def wait(test,seconds=60):
    end=time.monotonic()+seconds;last=None
    while time.monotonic()<end:
        try:
            r=test()
            if r:return r
        except (OSError,ValueError,AssertionError) as e:last=e
        time.sleep(.15)
    raise AssertionError(f'timed out: {last}')
def bridge(action,**values):
    token=uuid.uuid4().hex;target=CONFIG/'mod-change.request.json';tmp=target.with_suffix('.tmp');tmp.write_text(json.dumps(dict(id=token,action=action,**values)));tmp.replace(target)
    def read():
        file=CONFIG/'mod-change.response.json'
        if not file.exists():return None
        r=json.loads(file.read_text())
        if r.get('id')!=token:return None
        assert r['ok'],r
        return r
    return wait(read,30)
def commands(*text):return bridge('commands',commands=list(text))
def reject(command,**values):
    r=response(command,**values);assert not r['ok'],r;return r['error']
def setup():
    wait(lambda:call('status')['world_loaded'],150)
    assert call('status')['world']==f'local:{GAME}/saves/mod-change-test', 'Refusing to modify any world except the isolated test copy'
    wait(lambda:call('position'),90)
    if call('status')['screen'] is not None:
        call('key.tap',key='ESCAPE');time.sleep(.4)
    bridge('ready');call('input.reset');bridge('resume')
    commands('gamemode creative @PLAYER@','tp @PLAYER@ 0.5 100 0.5 0 0','fill -8 99 -8 8 99 8 stone','time set day','weather clear')
    time.sleep(1);record('isolated world loaded',status=call('status'))
def renewal():
    call('key.hold',key='W',ticks=12);a=call('status');time.sleep(.25)
    call('key.hold',key='W',ticks=40,renew=True);b=call('status');time.sleep(.5);c=call('status')
    assert a['held_keys'] and b['held_keys'] and c['held_keys'];wait(lambda:not call('status')['held_keys'],4)
    record('held key renews beyond initial deadline then expires',before=a['tick'],renewed=b['tick'],after_original_deadline=c['tick'])
    call('key.down',key='W');assert reject('key.hold',key='W',ticks=20)['code']=='INPUT_HELD';call('input.reset');record('renewal opt-in and reset release')
    call('key.hold',key='W',ticks=100,renew=True);bridge('f9');assert not call('status')['held_keys'];record('F9 releases renewed input');bridge('resume')
def menus():
    commands('tp @PLAYER@ 0.5 100 0.5 0 0','kill @e[type=minecraft:villager]', 'clear @PLAYER@','give @PLAYER@ emerald 32',
       'summon villager 2 100 0 {NoAI:1b,Invulnerable:1b,VillagerData:{profession:"minecraft:librarian",level:2,type:"minecraft:plains"},Offers:{Recipes:[{buy:{id:"minecraft:emerald",count:3},sell:{id:"minecraft:bookshelf",count:1},uses:0,maxUses:99,rewardExp:1b,xp:1}]}}','gamemode survival @PLAYER@')
    time.sleep(1.5);bridge('trade');m=wait(lambda:call('menu.snapshot'));(OUT/'merchant-before.json').write_text(json.dumps(m,indent=2))
    assert m['cursor_empty'] and m['offers'] and len(m['slots'])==3,m
    record('real server-opened merchant snapshot',menu=m)
    kw=dict(container_id=m['container_id'],state_id=m['state_id'],title=m['title'],slot=0,expected_name=m['slots'][0]['name'])
    err=reject('menu.click',**{**kw,'state_id':m['state_id']+1000});record('stale menu snapshot rejected',error=err)
    err=reject('menu.click',**{**kw,'slot':3});record('player inventory slots rejected',error=err)
    err=reject('menu.click',**{**kw,'slot':-1});record('invalid slot rejected',error=err)
    err=reject('menu.click',**{**kw,'title':'wrong title'});record('wrong menu title rejected',error=err)
    reg=call('macro.register',role='detection',name='Read-only menu probe');token=reg['macro_token'];assert call('menu.snapshot',macro_token=token)['offers']
    err=reject('menu.click',**kw,macro_token=token);assert err['code']=='FORBIDDEN';call('macro.exit',macro_token=token,reason='menu permission probe complete');record('detector reads menu but cannot click',error=err)
    before=call('inventory');m=call('menu.snapshot');offer=m['offers'][0];uses=offer['uses']
    call('menu.lock_select',container_id=m['container_id'],state_id=m['state_id'],offer=0,uses=uses)
    def ready():
        n=call('menu.snapshot');return n if n['slots'][2]['count']==1 else None
    n=wait(ready,10);call('menu.lock_take',container_id=n['container_id'],state_id=n['state_id'],offer=0,uses=uses)
    def traded():
        n=call('menu.snapshot');return n if n['offers'][0]['uses']==uses+1 and n['merchant_xp']>0 and n['cursor_empty'] else None
    after=wait(traded,10);inv=call('inventory');(OUT/'merchant-after.json').write_text(json.dumps(after,indent=2));(OUT/'inventory-trade.json').write_text(json.dumps(dict(before=before,after=inv),indent=2))
    assert inv['counts'].get('minecraft:bookshelf',0)==before['counts'].get('minecraft:bookshelf',0)+1
    payment=sum(slot['count'] for slot in after['slots'][:2] if slot['id']=='minecraft:emerald')
    assert inv['counts'].get('minecraft:emerald',0)+payment==before['counts'].get('minecraft:emerald',0)-3
    record('single real transaction confirmed by server and item balances',uses=after['offers'][0]['uses'],xp=after['merchant_xp'],cursor_empty=after['cursor_empty'])
    err=reject('menu.lock_take',container_id=after['container_id'],state_id=after['state_id'],offer=0,uses=uses);record('stale trade use count rejects replay',error=err)
    call('key.tap',key='ESCAPE');wait(lambda:call('status')['screen'] is None);record('closing menu restores normal screen')
def scans():
    commands('gamemode creative @PLAYER@','tp @PLAYER@ 0.5 100 0.5 0 0','setblock 2 100 2 purpur_block','setblock 3 100 2 end_rod','setblock 4 100 2 dragon_head','setblock 5 100 2 pointed_dripstone','setblock 6 100 2 spawner')
    time.sleep(1)
    def scan(**mode):
        r=call('detection.scan',begin=True,**mode);hits=list(r['hits']);count=1
        while not r['complete']:
            r=call('detection.scan',scan_id=r['scan_id']);hits.extend(r['hits']);count+=1
            assert count<10000
        return hits,count
    for mode,target in [({'pointed_dripstone':True},'pointed_dripstone'),({'end_city':True},'end_city'),({},'default')]:
        hits,count=scan(**mode)
        if target=='pointed_dripstone':assert any(h['x']==5 and h['y']==100 and h['z']==2 for h in hits) and all(h['type']=='pointed_dripstone' for h in hits)
        if target=='end_city':assert {'purpur_block','end_rod','dragon_head'}.issubset({h['type'] for h in hits})
        if target=='default':assert all(h['type'] not in ('pointed_dripstone','purpur_block','end_rod','dragon_head') for h in hits) and any(h['type']=='spawner' for h in hits)
        record('loaded-world scan '+target,batches=count,hits=hits)
    reg=call('macro.register',role='detection',name='Scan owner probe');token=reg['macro_token'];call('detection.scan',begin=True,end_city=True,macro_token=token)
    assert reject('detection.scan',begin=True)['code']=='SCAN_BUSY';call('macro.exit',macro_token=token,reason='scan owner stopped')
    r=call('detection.scan',begin=True,pointed_dripstone=True)
    while not r['complete']:r=call('detection.scan',scan_id=r['scan_id'])
    record('busy scan rejects overlap and owner exit releases scan')
def fishing():
    commands('gamemode survival @PLAYER@','clear @PLAYER@','give @PLAYER@ fishing_rod','fill -5 98 3 5 98 12 stone','fill -5 99 3 5 99 12 water','tp @PLAYER@ 0.5 100 0.5 0 15')
    time.sleep(.6);o=call('observe');assert o['fishing']['cast']==False,o;record('fishing idle snapshot',fishing=o['fishing'])
    call('mouse.click',button='right')
    o=wait(lambda:(lambda o:o if o['fishing']['cast'] else None)(call('observe')),6);record('actual rod input creates synchronized hook',fishing=o['fishing'])
    bridge('bite',value=True)
    o=wait(lambda:(lambda o:o if o['fishing']['biting'] else None)(call('observe')),5);record('server bite flag synchronized to client observation',fishing=o['fishing'])
    bridge('bite',value=False);wait(lambda:not call('observe')['fishing']['biting'],5);record('server bite flag clears in observation')
    call('mouse.click',button='right');wait(lambda:not call('observe')['fishing']['cast'],6);record('actual reel input removes hook and clears fishing snapshot',fishing=call('observe')['fishing'])
def extras():
    commands('gamemode survival @PLAYER@','clear @PLAYER@','setblock 2 100 -2 chest','data merge block 2 100 -2 {Items:[{Slot:0b,id:"minecraft:diamond",count:2,components:{"minecraft:custom_name":{text:"Menu probe"},"minecraft:lore":[{text:"Probe lore"}]}},{Slot:1b,id:"minecraft:emerald",count:1}]}')
    time.sleep(.5);bridge('chest');m=wait(lambda:call('menu.snapshot'));slot=m['slots'][0]
    assert slot['name']=='Menu probe' and slot['lore']==['Probe lore'] and slot['count']==2,m
    assert 'components' in slot['stack'];record('real chest menu preserves custom name, lore and item components',slot=slot)
    def click(snap,slot):return call('menu.click',container_id=snap['container_id'],state_id=snap['state_id'],title=snap['title'],slot=slot['slot'],expected_name=slot['name'])
    click(m,slot);m=wait(lambda:(lambda m:m if not m['cursor_empty'] else None)(call('menu.snapshot')))
    assert m['slots'][0]['count']==0;record('normal menu click picks up stack exactly once')
    err=reject('menu.click',container_id=m['container_id'],state_id=m['state_id'],title=m['title'],slot=1,expected_name=m['slots'][1]['name'])
    assert err['message']=='Cursor must be empty'
    assert not call('menu.snapshot')['cursor_empty'];record('occupied cursor blocks next API click without losing items',error=err)
    err=reject('menu.lock_take',container_id=m['container_id'],state_id=m['state_id'],offer=0,uses=0);record('trade operation rejects chest menu',error=err)
    call('key.tap',key='ESCAPE');wait(lambda:call('status')['screen'] is None)
    inv=call('inventory');assert inv['counts'].get('minecraft:diamond',0)==2;record('closing occupied-cursor container restores both diamonds',inventory=inv['counts'])
    assert call('chat.local',text='Mod API live check')['shown'];err=reject('chat.local',text='invalid\nmessage');record('local chat API displays valid message and rejects control characters',error=err)
    programs=CONFIG/'minecontrol-programs';(programs/'BrokenProbe.java').write_text('class BrokenProbe { not valid java }')
    assert bridge('start',file='BrokenProbe.java')['started'];wait(lambda:not bridge('inspect')['processes'],12);time.sleep(.3);assert not bridge('inspect')['sessions'];record('source startup failure cleans process and prepared session')
    call('key.hold',key='W',ticks=100,renew=True);call('detection.scan',begin=True,end_city=True)
    bridge('disconnect');wait(lambda:not call('status')['world_loaded']);assert not call('status')['held_keys'];assert not bridge('inspect')['sessions'];record('world disconnect releases renewed inputs and macro sessions')
    (CONFIG/'mod-change-load.trigger').touch();wait(lambda:call('status')['world_loaded'],90);wait(lambda:call('position'),60);bridge('ready');r=call('detection.scan',begin=True,pointed_dripstone=True)
    while not r['complete']:r=call('detection.scan',scan_id=r['scan_id'])
    record('world reload releases previous unfinished scan')

def emergency():
    programs=CONFIG/'minecontrol-programs';programs.mkdir(exist_ok=True)
    (programs/'UnregisteredProbe.java').write_text('class UnregisteredProbe { public static void main(String[] args) throws Exception { while(true) Thread.sleep(100); } }')
    bridge('resume');assert bridge('start',file='UnregisteredProbe.java')['started'];s=wait(lambda:(lambda s:s if s['pids'] else None)(bridge('inspect')),10);pids=s['pids']
    prepared=bridge('prepare')['token'];call('key.hold',key='W',ticks=100,renew=True);bridge('f9');s=bridge('inspect');assert not s['sessions'] and not s['captured'],s
    assert reject('key.down',key='W',macro_token=prepared)['code']=='NOT_REGISTERED'
    s=wait(lambda:(lambda s:s if not s['processes'] and not s['pids'] else None)(bridge('inspect')),6);assert not call('status')['held_keys'];record('physical F9 clears prepared tokens, unregistered process and all input',terminated_pids=pids,state=s)
    assert reject('macro.register',role='execution',name='automatic restart')['code']=='SYSTEM_DISABLED';bridge('resume');record('emergency blocks automatic restart until manual resume')
try:
    setup()
    for part,func in [('renewal',renewal),('menus',menus),('scans',scans),('fishing',fishing),('emergency',emergency),('extras',extras)]:
        if args.part in ('all',part):func()
    record('requested API checks complete',part=args.part)
    (OUT/'failure.json').unlink(missing_ok=True)
except BaseException as e:
    (OUT/'failure.json').write_text(json.dumps(dict(error=repr(e),checks=len(checks)),indent=2));raise
finally:
    try:call('input.reset')
    except Exception:pass
