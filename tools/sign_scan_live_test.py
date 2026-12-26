#!/usr/bin/env python3
"""Live 26.2 sign checks. Use ONLY an isolated test-world copy (modifies a small fixture).

Launch: ./gradlew runClient -Pmc=26.2 -PrunDir=run-sign-test-26.2 -x downloadAssets --offline
The run directory must contain only a disposable copied world and use port 25589.
"""
import importlib.util
import json
from pathlib import Path
import subprocess
import sys
import time
import uuid

ROOT = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location('minectl', ROOT / 'cli/minectl.py')
cli = importlib.util.module_from_spec(spec)
spec.loader.exec_module(cli)
PORT = 25589
OUT = ROOT / 'docs/sign-scan-test/results.json'
records = []


def raw(command, **values):
    return cli.exchange(dict(id=uuid.uuid4().hex, command=command, **values), PORT, 20)


def call(command, **values):
    response = raw(command, **values)
    assert response['ok'], response
    return response['result']


def wait_for(check, seconds=45):
    deadline = time.monotonic() + seconds
    last = None
    while time.monotonic() < deadline:
        try:
            value = check()
            if value:
                return value
        except (OSError, ValueError, AssertionError) as error:
            last = str(error)
        time.sleep(.25)
    raise AssertionError(f'Timeout: {last}')


def record(name, **data):
    records.append(dict(check=name, **data))
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text(json.dumps(dict(version='26.2', checks=records), ensure_ascii=False, indent=2) + '\n')
    print('PASS', name, flush=True)


def click(label):
    widget = next(w for w in call('ui.list') if w['label'] == label and w['enabled'])
    call('ui.click', widget=widget['id'])


def command(text):
    call('chat.command', text=text)
    time.sleep(.15)


def main():
    state = wait_for(lambda: call('status'), 120)
    if not state['world_loaded']:
        wait_for(lambda: (call('status')['screen'] or '').endswith(('TitleScreen', 'SelectWorldScreen', 'AccessibilityOnboardingScreen')))
        if (call('status')['screen'] or '').endswith('AccessibilityOnboardingScreen'):
            click('Continue')
        if (call('status')['screen'] or '').endswith('TitleScreen'):
            click('Singleplayer')
        wait_for(lambda: any(w['label'] == 'Play Selected World' for w in call('ui.list')))
        listing = next(w for w in call('ui.list') if w['type'] == 'WorldSelectionList')
        call('mouse.goto', x=listing['x']+listing['width']/2, y=listing['y']+18)
        call('mouse.click', button='left')
        wait_for(lambda: any(w['label'] == 'Play Selected World' and w['enabled'] for w in call('ui.list')))
        click('Play Selected World')
        def loaded():
            state = call('status')
            if state['world_loaded'] and state['screen'] is None:
                return state
            for w in call('ui.list'):
                if w['label'] in ["I know what I'm doing!", 'Proceed', 'Continue'] and w['enabled']:
                    call('ui.click', widget=w['id'])
            return False
        wait_for(loaded, 120)
    command('gamemode creative')
    command('tp @s 0 110 0 180 0')
    wait_for(lambda: abs(call('position')['y'] - 110) < 1)
    # Across negative/positive chunk boundaries, with standing/wall/hanging variants.
    fixtures = [
        dict(pos=[-1,110,2], block='oak_sign[rotation=0]', front=['正面中文','第二行','','末行'], back=['背面中文','','Back 3','背面末行']),
        dict(pos=[0,110,2], block='spruce_wall_sign[facing=north]', front=['墙牌正面','A','B','C'], back=['墙牌背面','1','','4']),
        dict(pos=[1,110,2], block='oak_hanging_sign[attached=true,rotation=0]', front=['悬挂牌正面','','三','四'], back=['悬挂牌背面','二','','四']),
    ]
    command('fill -2 108 1 2 113 3 air')
    command('setblock -1 109 2 stone')
    command('setblock 0 110 3 stone')
    command('setblock 1 111 2 stone')
    for fixture in fixtures:
        x,y,z = fixture['pos']
        # Modern SNBT text components, including styled + sibling text on one line.
        front = list(fixture['front'])
        if x == -1:
            front[0] = dict(text='正面', color='gold', extra=[dict(text='中文', bold=True)])
        nbt = dict(front_text=dict(messages=front), back_text=dict(messages=fixture['back']), is_waxed=True)
        command(f'setblock {x} {y} {z} {fixture["block"]}' + json.dumps(nbt, ensure_ascii=False, separators=(',', ':')))
    def query_ready():
        result = call('signs.query', **{'from':[-1,110,2], 'to':[1,110,2]})
        assert result['sign_count'] == 3, result
        for actual, expected in zip(result['signs'], fixtures):
            assert actual['front'] == expected['front'] and actual['back'] == expected['back'], (actual, expected)
        return result
    region = wait_for(query_ready)
    record('region: standing, wall and hanging signs; both sides and empty lines', fixtures=fixtures, result=region)
    for fixture in fixtures:
        point = call('signs.query', pos=fixture['pos'])
        assert point['sign_count'] == 1 and point['volume'] == 1, point
        sign = point['signs'][0]
        assert sign['front'] == fixture['front'] and sign['back'] == fixture['back'], point
        assert sign['pos'] == dict(zip(('x','y','z'), fixture['pos'])), point
        record('point: '+fixture['block'], result=point)
    reversed_box = call('signs.query', **{'from':[1,110,2], 'to':[-1,110,2]})
    assert reversed_box['signs'] == region['signs'] and reversed_box['volume'] == 3
    record('reversed inclusive corners and negative chunk boundary', result=reversed_box)
    empty = call('signs.query', pos=[2,110,2])
    assert empty['sign_count'] == 0 and empty['signs'] == []
    record('non-sign point returns empty list', result=empty)
    # Exercise actual CLI, including the single-point from=to path.
    for corners, count in [([-1,110,2],1), ([-1,110,2,1,110,2],3)]:
        output = subprocess.check_output([sys.executable, str(ROOT/'cli/minectl.py'), '--port', str(PORT), 'signs', *map(str,corners)], text=True)
        response = json.loads(output)
        assert response['ok'] and response['result']['sign_count'] == count, response
        for actual, expected in zip(response['result']['signs'], fixtures):
            assert actual['front'] == expected['front'] and actual['back'] == expected['back']
        record('CLI '+str(corners), response=response)
    for args, code in [
        (dict(pos=[1000000,110,1000000]), 'CHUNK_NOT_LOADED'),
        (dict(pos=[0,320,0]), 'OUT_OF_HEIGHT'),
        ({'from':[0,0,0], 'to':[100,100,100]}, 'REGION_TOO_LARGE'),
        (dict(pos=[0.5,110,0]), 'INVALID_ARGUMENT'),
    ]:
        response = raw('signs.query', **args)
        assert not response['ok'] and response['error']['code'] == code, response
        record('reject '+code, response=response)
    # Mutating server text after initial synchronization must appear in subsequent reads.
    updated = ['背面已更新','同步测试','','末行更新']
    command('data merge block -1 110 2 ' + json.dumps(dict(back_text=dict(messages=updated)), ensure_ascii=False, separators=(',', ':')))
    wait_for(lambda: call('signs.query', pos=[-1,110,2])['signs'][0]['back'] == updated)
    record('updated back text synchronized', result=call('signs.query', pos=[-1,110,2]))
    call('input.reset')
    call('key.tap', key='ESCAPE')
    wait_for(lambda: any(w['label']=='Save and Quit to Title' for w in call('ui.list')))
    click('Save and Quit to Title')
    wait_for(lambda: not call('status')['world_loaded'] and (call('status')['screen'] or '').endswith('TitleScreen'))
    response = raw('signs.query', pos=[-1,110,2])
    assert not response['ok'] and response['error']['code'] == 'WORLD_LOADING', response
    record('reject query without a ready world after saving isolated test world', response=response)
    print(f'All {len(records)} live checks passed; evidence: {OUT}', flush=True)


if __name__ == '__main__':
    main()
