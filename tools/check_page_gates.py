#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
检查「每个页面的开关是否接入了该页面的总开关」。

用法（仓库根目录）：
    python3 tools/check_page_gates.py
    python3 tools/check_page_gates.py --strict   # 有 WARN 也返回 1

背景：
    设置页里每个 PageSpec 可能带 masterKey（页面总开关）。页内每个开关
    都应该在 Cfg 的访问器里带上该页的 gate（flyopGate / sugGate / gameGate /
    flyUiGate ...），否则用户关掉页面总开关后这些功能照样生效。

判定方式（启发式，够用）：
    1. Pages.kt 里解析 PageSpec：title / masterKey / 页内所有 `key = "..."`。
    2. Cfg.kt 里解析 `const val K_X = "oupao_x"`，以及每个访问器用了哪个 gate。
    3. 对每个有 masterKey 的页面：行 key 的访问器里必须出现该页对应的 gate。

输出：
    OK    访问器已带页面 gate
    WARN  访问器用了别的 gate（多半是 plainGate）→ 需要改，或在消费端补 Cfg.xxx()
    INFO  没有统一访问器（直接 Cfg.getInt/getStr 读）→ 人工确认消费端
    SKIP  页面没有 masterKey（不需要接线）
"""
import re
import sys
import pathlib

ROOT = pathlib.Path(__file__).resolve().parent.parent
CFG = ROOT / "app/src/main/kotlin/com/oupao/wiz/Cfg.kt"
PAGES = ROOT / "app/src/main/kotlin/com/oupao/wiz/Pages.kt"

# 页面总开关 masterKey -> 该页应使用的 gate 函数名
GATE_OF_MASTER = {
    "oupao_light_open": "lightGate",
    "oupao_fly_master": "flyGate",
    "oupao_flyop_master": "flyopGate",
    "oupao_sug_master": "sugGate",
    "oupao_game_master": "gameGate",
    "oupao_fly_ui": "flyUiGate",
    "oupao_idx_master": "idxBool",      # 引索页用 idxBool 体系
}

GATE_NAMES = (
    "flyopGate", "sugGate", "gameGate", "plainGate", "flyUiGate", "lightGate",
    "idxBool", "crossProcGate", "flyGate", "eggGate",
)

# 访问器里直接调 *Master() 的也算接了对应总开关
MASTER_CALLS = {
    "flyopMaster()": "flyopGate",
    "sugMaster()": "sugGate",
    "gameMaster()": "gameGate",
    "flyUi()": "flyUiGate",
    "flyMaster()": "flyGate",
}

# 明确「不受该页总开关约束」的键：key -> 原因
WHITELIST = {
    "oupao_idx_game": "引索体系（idxBool），属于字母引索页",
    "oupao_fly_range": "数值键：只在菜单已打开（flyMaster）的路径里读取",
    "oupao_icon_size": "数值键：只在菜单已打开（flyMaster）的路径里读取",
    "oupao_fly_scale": "数值键：只在菜单已打开（flyMaster）的路径里读取",
    "oupao_fly_stay_off": "开关：只在菜单已打开（flyMaster）的路径里读取",
    "oupao_sug_word": "模板开关：Sug 内部在 sugMaster 通过的路径里读取",
    "oupao_fly_ui_bar": "访问器是 plainGate，但消费端 FlyBar.java:26 已判 Cfg.flyUi()",
    "oupao_fly_border_off": "访问器是 plainGate，但消费端 FlyB$C1 已判 Cfg.flyUi()",
    "oupao_light_open": "NAV_SWITCH 入口，功能的独立页面（轻量打开）没有总开关",
    "oupao_status_lyrics_size": "数值滑条：走 flyUiGateNumber（页面关闭时返回默认值），不是布尔门控",
    "oupao_own_screen_ocr": "功能根页总开关，不属于任何 PageSpec 页面",
    "oupao_ocr_one_finger": "功能根页总开关的子选项（受 oupao_own_screen_ocr 约束），不属于任何 PageSpec 页面",
}


def parse_consts(cfg: str):
    const2str = dict(re.findall(r'const val (K_\w+)\s*=\s*"([^"]+)"', cfg))
    return const2str, {v: k for k, v in const2str.items()}


def parse_accessors(cfg: str):
    """K_XXX -> [(funName, gate)]"""
    acc = {}
    for m in re.finditer(r'fun (\w+)\([^)]*\)\s*[:=][^\n]*', cfg):
        text = m.group(0)
        for k in re.findall(r'K_[A-Z0-9_]+', text):
            found = {n for n in GATE_NAMES if n in text}
            found |= {v for k2, v in MASTER_CALLS.items() if k2 in text}
            if not found:
                found = {"other"}
            acc.setdefault(k, []).append((m.group(1), found))
    return acc


def parse_pages(pages: str):
    starts = [m.start() for m in re.finditer(r'\n    \d+ to PageSpec\(', pages)]
    out = []
    for i, start in enumerate(starts):
        end = starts[i + 1] if i + 1 < len(starts) else len(pages)
        block = pages[start:end]
        title = re.search(r'title = "([^"]+)"', block)
        master = re.search(r'masterKey = "([^"]+)"', block)
        keys = re.findall(r'key = "([^"]+)"', block)
        out.append((title.group(1) if title else "?", master.group(1) if master else None, keys))
    return out


def main():
    strict = "--strict" in sys.argv[1:]

    if not CFG.exists() or not PAGES.exists():
        print("找不到 Cfg.kt / Pages.kt，请在仓库根目录运行")
        return 2

    cfg = CFG.read_text(encoding="utf-8")
    pages = PAGES.read_text(encoding="utf-8")
    const2str, str2const = parse_consts(cfg)
    acc = parse_accessors(cfg)

    warns = infos = 0
    for title, master, keys in parse_pages(pages):
        if not master:
            print(f"SKIP  {title}：该页没有总开关")
            continue
        want = GATE_OF_MASTER.get(master)
        print(f"\n== {title}   master={master}   期望 gate={want or '（未登记）'}   行数={len(keys)}")
        for k in keys:
            const = str2const.get(k)
            if const is None:
                print(f"  INFO  {k:<30} 不是 Cfg 常量（可能由其它键间接控制）")
                infos += 1
                continue
            entries = acc.get(const, [])
            if not entries:
                print(f"  INFO  {k:<30} 没有统一访问器（消费端直接读，需人工确认）")
                infos += 1
                continue
            if k in WHITELIST:
                print(f"  SKIP  {k:<30} 白名单：{WHITELIST[k]}")
                continue
            gates = set().union(*[g for _, g in entries])
            if want and want in gates:
                print(f"  OK    {k:<30} gate={{{','.join(sorted(gates))}}}")
            elif gates == {"plainGate"}:
                print(f"  WARN  {k:<30} 只有 plainGate → 关页面总开关不会失效")
                warns += 1
            else:
                print(f"  WARN  {k:<30} gate={{{','.join(sorted(gates))}}} 与页面 gate({want}) 不一致")
                warns += 1

    print(f"\n合计：WARN={warns}  INFO={infos}")
    print("WARN 处理：把 Cfg 里该 key 的访问器换成页面 gate；")
    print("           若功能确实不受页面总开关约束，在下方白名单登记并注明原因。")
    return 1 if (strict and warns) else 0


if __name__ == "__main__":
    sys.exit(main())
