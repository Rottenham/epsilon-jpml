"""Converts 4-player mjai logs (one event per line, .mjson or .mjson.gz) to tenhou.net/6 JSON plus an HTML file that opens
per-round links in the tenhou.net/6 viewer: the viewer shows one round per log, so OUT/<id>.urls.txt holds one
link per round of the hanchan, one per line, and <id>.html lists them (the log rides in the URL fragment, which the browser never sends to the server).
Red fives are written as plain fives (JPML has no red dora); mjai does not say which dragon a sangenpai han is for.

Usage: mjai2tenhou6.py OUT_DIR LOG... [--name LABEL=DISPLAY]... [--title TEXT]
LABEL is a player name in the log's start_game (prism:00210, prism:v760-jpml, ...); unmapped labels stay as they are."""
import argparse, gzip, json, os, urllib.parse

HONORS = {'E': 41, 'S': 42, 'W': 43, 'N': 44, 'P': 45, 'F': 46, 'C': 47}
WIND = '東南西北'
YAKU = {
    'menzenchin_tsumoho': '門前清自摸和', 'reach': '立直', 'ippatsu': '一発', 'chankan': '槍槓', 'rinshankaiho': '嶺上開花',
    'haiteiraoyue': '海底摸月', 'houteiraoyui': '河底撈魚', 'pinfu': '平和', 'tanyaochu': '断幺九', 'ipeko': '一盃口',
    'sangenpai': '役牌 三元牌', 'double_reach': '両立直', 'chiitoitsu': '七対子', 'honchantaiyao': '混全帯幺九',
    'ikkitsukan': '一気通貫', 'sanshokudojun': '三色同順', 'sanshokudoko': '三色同刻', 'sankantsu': '三槓子',
    'toitoiho': '対々和', 'sananko': '三暗刻', 'shosangen': '小三元', 'honroto': '混老頭', 'ryanpeko': '二盃口',
    'junchantaiyao': '純全帯幺九', 'honiso': '混一色', 'chiniso': '清一色', 'dora': 'ドラ', 'uradora': '裏ドラ',
    'akadora': '赤ドラ', 'tenho': '天和', 'chiho': '地和', 'daisangen': '大三元', 'suanko': '四暗刻', 'tsuiso': '字一色',
    'ryuiso': '緑一色', 'chinroto': '清老頭', 'kokushimuso': '国士無双', 'daisushi': '大四喜', 'shosushi': '小四喜',
    'sukantsu': '四槓子', 'churenpoton': '九蓮宝燈',
}
LIMITS = [(13, '役満'), (11, '三倍満'), (8, '倍満'), (6, '跳満'), (5, '満貫')]


def tile(pai):
    return HONORS[pai] if pai in HONORS else {'m': 10, 'p': 20, 's': 30}[pai[1]] + int(pai[0])


def point_text(hora, dealer, honba):
    actor, target, deltas = hora['actor'], hora['target'], hora['deltas']
    limit = next((name for least, name in LIMITS if hora['fan'] >= least), None)
    if limit is None and hora['hora_points'] >= (12000 if actor == dealer else 8000):
        limit = '満貫'
    head = limit or f"{hora['fu']}符{hora['fan']}飜"
    if actor != target:
        return f"{head}{hora['hora_points']}点"
    pays = sorted({-deltas[seat] - 100 * honba for seat in range(4) if seat != actor})
    return f'{head}{pays[0]}点∀' if actor == dealer else f'{head}{pays[0]}-{pays[-1]}点'


def yaku_texts(hora, seat_wind, round_wind):
    texts = []
    for name, fan in hora['yakus']:
        if fan:
            label = {'jikaze': f'自風 {seat_wind}', 'bakaze': f'場風 {round_wind}'}.get(name, YAKU.get(name, name))
            texts.append(f'{label}(役満)' if fan >= 13 and name not in ('dora', 'uradora') else f'{label}({fan}飜)')
    return texts


def meld(event, marker):
    called, used = tile(event['pai']), [str(tile(pai)) for pai in event['consumed']]
    if marker == 'c':
        return f'c{called}' + ''.join(used)
    relative = (event['target'] - event['actor']) % 4  # 3 left, 2 across, 1 right
    used.insert({3: 0, 2: 1, 1: len(used)}[relative], f'{marker}{called}')
    return ''.join(used)


# JPML rank points by the number of seats at 30000 or more (Epsilon JpmlScore.RANK_POINTS); ties split the shared ranks.
RANK_POINTS = [[8, 4, -4, -8], [12, -1, -3, -8], [8, 4, -4, -8], [8, 3, 1, -12], [0, 0, 0, 0]]


def jpml_points(final):
    """Seat -> JPML final points: (score - 30000) / 1000 + rank points."""
    floating = sum(score >= 30000 for score in final)
    points = {}
    for seat, own in enumerate(final):
        above = sum(other > own for other in final)
        tied = sum(other == own for other in final)
        shared = sum(RANK_POINTS[floating][rank] for rank in range(above, above + tied)) / tied
        points[seat] = round((own - 30000) / 1000 + shared, 1)
    return points


def convert(events, names, title):
    log, final = [], None
    for event in events:
        kind = event['type']
        if kind == 'start_kyoku':
            dealer, honba = event['oya'], event['honba']
            round_wind = WIND['ESW'.index(event['bakaze'])]
            hands = [sorted(tile(pai) for pai in hand) for hand in event['tehais']]
            takes, discards, pons, riichi = [[] for _ in range(4)], [[] for _ in range(4)], {}, [False] * 4
            head = [[{'E': 0, 'S': 4, 'W': 8}[event['bakaze']] + event['kyoku'] - 1, honba, event['kyotaku']],
                    event['scores'], [tile(event['dora_marker'])], []]
            result = []
        elif kind == 'tsumo':
            takes[event['actor']].append(tile(event['pai']))
        elif kind == 'dahai':
            actor = event['actor']
            mark = 60 if event['tsumogiri'] else tile(event['pai'])
            discards[actor].append(f'r{mark}' if riichi[actor] else mark)
            riichi[actor] = False
        elif kind == 'reach':
            riichi[event['actor']] = True
        elif kind in ('chi', 'pon', 'daiminkan'):
            text = meld(event, {'chi': 'c', 'pon': 'p', 'daiminkan': 'm'}[kind])
            takes[event['actor']].append(text)
            if kind == 'pon':
                pons[(event['actor'], tile(event['pai']))] = text
            if kind == 'daiminkan':
                discards[event['actor']].append(0)
        elif kind == 'kakan':
            pon = pons[(event['actor'], tile(event['pai']))]
            discards[event['actor']].append(pon.replace('p', f"k{tile(event['pai'])}", 1))
        elif kind == 'ankan':
            used = [str(tile(pai)) for pai in event['consumed']]
            discards[event['actor']].append(''.join(used[:3]) + 'a' + used[3])
        elif kind == 'dora':
            head[2].append(tile(event['dora_marker']))
        elif kind == 'hora':
            actor = event['actor']
            result = result or ['和了']
            result += [event['deltas'], [actor, event['target'], actor, point_text(event, dealer, honba)]
                       + yaku_texts(event, WIND[(actor - dealer) % 4], round_wind)]
        elif kind == 'ryukyoku':
            result = ['流局', event['deltas']]
        elif kind == 'end_kyoku':
            log.append(head + [part for seat in range(4) for part in (hands[seat], takes[seat], discards[seat])] + [result])
        elif kind == 'end_game':
            final = event['scores']
    points = jpml_points(final)
    return {'title': [title, ''], 'name': names,
            'rule': {'disp': '連盟公式ルール(赤なし・一発/裏/槓ドラなし)', 'aka': 0, 'aka51': 0, 'aka52': 0, 'aka53': 0},
            'log': log, 'sc': [value for seat in range(4) for value in (final[seat], points[seat])]}


def compact(game):
    return json.dumps(game, ensure_ascii=False, separators=(',', ':'))


def link(game):
    return 'https://tenhou.net/6/#json=' + urllib.parse.quote(compact(game), safe='[]{},:-.')


def round_name(head):
    number, honba, _ = head
    return f'{"東南西"[number // 4]}{number % 4 + 1}局 {honba}本場'


def round_scores(game, index):
    """sc of one round's log: the game's sc after the last round, else the scores after the round (points 0)."""
    if index == len(game['log']) - 1:
        return game['sc']
    return [value for score in game['log'][index + 1][1] for value in (score, 0)]


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('out')
    parser.add_argument('logs', nargs='+')
    parser.add_argument('--name', action='append', default=[])
    parser.add_argument('--title', default='JPML 連盟公式ルール 自己対局')
    args = parser.parse_args()
    display = dict(pair.split('=', 1) for pair in args.name)
    os.makedirs(args.out, exist_ok=True)
    for path in args.logs:
        opener = gzip.open if path.endswith('.gz') else open
        with opener(path, 'rt', encoding='utf8') as stream:
            events = [json.loads(line) for line in stream if line.strip()]
        labels = next(event['names'] for event in events if event['type'] == 'start_game')
        game = convert(events, [display.get(label, label) for label in labels], args.title)
        stem = os.path.join(args.out, os.path.basename(path).split('.')[0])
        open(stem + '.tenhou6.json', 'w', encoding='utf8').write(compact(game))
        urls = [link(dict(game, title=[game['title'][0], round_name(kyoku[0])], log=[kyoku],
                          sc=round_scores(game, index))) for index, kyoku in enumerate(game['log'])]
        open(stem + '.urls.txt', 'w', encoding='utf8').write(''.join(url + chr(10) for url in urls))
        items = ''.join(f'<li><a href="{url}">{round_name(kyoku[0])}</a></li>' for url, kyoku in zip(urls, game['log']))
        open(stem + '.html', 'w', encoding='utf8').write(
            f'<!DOCTYPE html><meta charset="utf-8"><title>{" / ".join(game["name"])}</title>'
            f'<p>{" / ".join(game["name"])}</p><ol>{items}</ol>' + chr(10))
        print(stem + '.html', ' | '.join(f'{name} {game["sc"][2 * seat]} ({game["sc"][2 * seat + 1]:+})'
                                         for seat, name in enumerate(game['name'])))


if __name__ == '__main__':
    main()
