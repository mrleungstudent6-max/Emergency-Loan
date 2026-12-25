# Emergency Loan 緊急借貸

**You died. No tools, no blocks, no XP? Type `/loan`.**

Get basic supplies on the spot. If you have XP, it pays. If you don't, you give up part of your **max health** instead, and earn it back with the XP you collect later.

## What you can get

| Item | Price in XP | Without XP |
|---|---|---|
| 1 Iron Pickaxe | 300 | -3 max health |
| 1 Iron Axe | 300 | -3 max health |
| 64 Oak Planks | 200 | -2 max health |
| 64 Dirt | 100 | -1 max health |

1 max health = 1 HP = half a heart. Players normally have 20.

## How to use

Type `/loan` and click **[Borrow]**. That's it.

You can also type `/loan borrow pickaxe`, `axe`, `wood` or `dirt`.

## Rules

- XP pays first. Only the part it cannot cover is taken from your max health (1 XP point = 0.01 max health).
- While you owe max health, XP you earn buys it back **automatically**. There is no repay command. Your XP bar stays empty until the loan is cleared.
- You always keep at least 2 max health (1 heart).
- Dying, logging out or restarting the server does not clear your debt.
- XP is counted in points, not levels.
- If your inventory is full, the items drop at your feet.

## Installation

- Download the file that matches your loader and Minecraft version.
- Multiplayer: only the server needs the mod. Single player: install it on your own game.
- Fabric API is not required.

## Configuration

Edit `config/emergency_loan.properties` to change items, amounts, prices, the XP rate and the minimum health.
Messages are in English by default. For Traditional Chinese, set `language=zh_tw`.

---

# 中文介紹

**死咗,冇工具、冇方塊、冇 XP?打 `/loan`。**

有 XP 就直接用 XP 畀;冇 XP 就用部分**生命上限**抵押,之後賺到嘅 XP 會自動贖回。

| 物品 | 用 XP 畀 | 冇 XP |
|---|---|---|
| 鐵鎬 ×1 | 300 | -3 生命上限 |
| 鐵斧 ×1 | 300 | -3 生命上限 |
| 橡木材 ×64 | 200 | -2 生命上限 |
| 泥土 ×64 | 100 | -1 生命上限 |

- 打 `/loan`,撳 **[Borrow]** 就得。
- 先扣 XP,唔夠嘅部分先扣生命上限(1 點 XP = 0.01 生命上限)。
- 欠住嗰陣,賺到嘅 XP 會自動贖回,唔使打指令;還清之前 XP 儲唔起。
- 最少會剩返 2 生命上限(1 粒心)。
- 死亡、登出或者重開 server 都唔會清債。
- 多人遊戲只需要 server 裝,唔需要 Fabric API。
- 預設係英文;想用中文,喺 `config/emergency_loan.properties` 設定 `language=zh_tw`。
