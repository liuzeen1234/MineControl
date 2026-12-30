#!/usr/bin/env python3
"""MineControl CLI. Python 3.9+, standard library only."""
import argparse
import json
import os
import socket
import sys
import uuid


def parser():
    root = argparse.ArgumentParser(description=__doc__)
    root.add_argument('--port', type=int, default=int(os.environ.get('MINECONTROL_PORT', '25580')))
    root.add_argument('--timeout', type=float, default=20.0, help='socket timeout in seconds')
    sub = root.add_subparsers(dest='group', required=True)
    sub.add_parser('ping')
    sub.add_parser('status')
    sub.add_parser('observe')
    sub.add_parser('position')
    sub.add_parser('inventory')
    menu = sub.add_parser('menu').add_subparsers(dest='action', required=True)
    menu.add_parser('snapshot')
    menu_click = menu.add_parser('click')
    menu_click.add_argument('container_id', type=int)
    menu_click.add_argument('state_id', type=int)
    menu_click.add_argument('title')
    menu_click.add_argument('slot', type=int)
    menu_click.add_argument('expected_name')
    region = sub.add_parser('region', help='query an inclusive coordinate box as MCBLUEPRINT v3')
    region.add_argument('corners', type=int, nargs=6, metavar='N', help='x1 y1 z1 x2 y2 z2')
    region.add_argument('--text', action='store_true', help='print only the v3 blueprint')
    signs = sub.add_parser('signs', help='read both sides of signs at a point or inclusive box')
    signs.add_argument('corners', type=int, nargs='+', metavar='N', help='x y z or x1 y1 z1 x2 y2 z2')
    ui = sub.add_parser('ui').add_subparsers(dest='action', required=True)
    ui.add_parser('list')
    click = ui.add_parser('click'); click.add_argument('widget', type=int)
    toggle = ui.add_parser('set'); toggle.add_argument('widget', type=int); toggle.add_argument('value', choices=['on', 'off'])
    text = ui.add_parser('type'); text.add_argument('widget', type=int); text.add_argument('text'); text.add_argument('--mode', choices=['replace', 'append'], default='replace')
    keys = sub.add_parser('key').add_subparsers(dest='action', required=True)
    for action in ['tap', 'down', 'up', 'hold']:
        item = keys.add_parser(action); item.add_argument('key')
        if action == 'tap':
            item.add_argument('--as-physical', action='store_true', default=argparse.SUPPRESS)
        if action == 'hold': item.add_argument('ticks', type=int)
    mouse = sub.add_parser('mouse').add_subparsers(dest='action', required=True)
    for action in ['click', 'down', 'up', 'hold']:
        item = mouse.add_parser(action); item.add_argument('button', choices=['left', 'right'])
        if action == 'hold': item.add_argument('ticks', type=int)
    move = mouse.add_parser('move'); move.add_argument('dx', type=float); move.add_argument('dy', type=float)
    goto = mouse.add_parser('goto'); goto.add_argument('x', type=float); goto.add_argument('y', type=float)
    capture = sub.add_parser('input').add_subparsers(dest='action', required=True)
    capture.add_parser('reset')
    capture.add_parser('block').add_argument('blocked', choices=['on', 'off'])
    screen = sub.add_parser('wait').add_subparsers(dest='action', required=True).add_parser('screen')
    screen.add_argument('screen'); screen.add_argument('--timeout-ms', type=int, default=10000)
    macro = sub.add_parser('macro').add_subparsers(dest='action', required=True)
    macro.add_parser('run').add_argument('file')
    macro.add_parser('status')
    macro.add_parser('stop')
    return root


def make_request(args):
    values = vars(args).copy()
    group = values.pop('group')
    action = values.pop('action', None)
    for name in ['port', 'timeout']:
        values.pop(name)
    if group == 'signs':
        corners = values.pop('corners')
        if len(corners) not in (3, 6):
            raise ValueError('signs expects 3 or 6 coordinates')
        return {'id': uuid.uuid4().hex, 'command': 'signs.query', 'from': corners[:3], 'to': corners[3:] if len(corners) == 6 else corners[:3]}
    if group == 'region':
        corners = values.pop('corners')
        values.pop('text', None)
        return {'id': uuid.uuid4().hex, 'command': 'region.query', 'from': corners[:3], 'to': corners[3:]}
    if group == 'ui' and action == 'set':
        values['value'] = values['value'] == 'on'
    if group == 'input' and action == 'block':
        values['blocked'] = values['blocked'] == 'on'
    if group == 'macro' and action == 'run':
        with open(values.pop('file'), encoding='utf-8') as stream:
            values['script'] = json.load(stream)
        if not isinstance(values['script'], list):
            raise ValueError('macro file must contain a JSON array')
    return {'id': uuid.uuid4().hex, 'command': group + ('.' + action if action else ''), **values}


def exchange(request, port, timeout):
    if not 1 <= port <= 65535 or timeout <= 0:
        raise ValueError('port must be 1..65535 and timeout must be positive')
    with socket.create_connection(('127.0.0.1', port), timeout) as connection:
        connection.sendall((json.dumps(request, ensure_ascii=False) + '\n').encode('utf-8'))
        with connection.makefile('rb') as stream:
            line = stream.readline(1048577)
        if not line.endswith(b'\n') or len(line) > 1048576:
            raise ValueError('missing, incomplete or oversized response')
    response = json.loads(line)
    if not isinstance(response, dict) or response.get('id') != request['id'] or not isinstance(response.get('ok'), bool):
        raise ValueError('invalid response or mismatched request id')
    return response


def main(argv=None):
    args = parser().parse_args(argv)
    try:
        request = make_request(args)
        response = exchange(request, args.port, args.timeout)
    except (OSError, ValueError) as error:
        print(f'minectl: {error}. Check the client and port; after a timeout inspect status before retrying.', file=sys.stderr)
        return 2
    if args.group == 'region' and getattr(args, 'text', False) and response['ok']:
        print(response['result']['blueprint'], end='')
    else:
        print(json.dumps(response, ensure_ascii=False, indent=2))
    return 0 if response['ok'] else 1


if __name__ == '__main__':
    sys.exit(main())
