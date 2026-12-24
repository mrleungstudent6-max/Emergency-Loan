# Emergency Loan 緊急借貸

**No tools? No blocks? Borrow them now, and pay with your own max health.**

Take an emergency loan of basic supplies by giving up part of your max health, then earn it back with XP.

## What you can borrow

| Command | You get | Max health | XP to repay |
|---|---|---|---|
| `/loan borrow pickaxe` | 1 Iron Pickaxe | -3 | 300 |
| `/loan borrow axe` | 1 Iron Axe | -3 | 300 |
| `/loan borrow wood` | 64 Oak Planks | -2 | 200 |
| `/loan borrow dirt` | 64 Dirt | -1 | 100 |

1 max health = 1 HP = half a heart. Players normally have 20.

## How to use

- `/loan` opens a clickable chat menu
- `/loan repay <XP>` repays part of your debt (1 XP point = 0.01 max health)
- `/loan repay all` repays as much as your XP allows

## Rules

- You always keep at least 2 max health (1 heart).
- Dying, logging out or restarting the server does not clear your debt.
- XP is counted in points, not levels, and you are never charged more than you owe.
- If your inventory is full, the items drop at your feet.

## Installation

- Download the file that matches your loader and Minecraft version.
- Multiplayer: only the server needs the mod. Single player: install it on your own game.
- Fabric API is not required.

## Configuration

Edit `config/emergency_loan.properties` to change items, amounts, prices, the XP rate and the minimum health.
**Messages are in Traditional Chinese by default. For English, set `language=en_us`** and restart.

---

# 中文介紹

**冇工具?冇方塊?即刻借,用自己嘅生命上限做抵押。**

用部分生命上限換取緊急物資,之後儲 XP 贖回。

## 可以借咩

| 指令 | 借到 | 生命上限 | 贖回 XP |
|---|---|---|---|
| `/loan borrow pickaxe` | 鐵鎬 ×1 | -3 | 300 |
| `/loan borrow axe` | 鐵斧 ×1 | -3 | 300 |
| `/loan borrow wood` | 橡木材 ×64 | -2 | 200 |
| `/loan borrow dirt` | 泥土 ×64 | -1 | 100 |

1 生命上限 = 1 HP = 半粒心,玩家一般有 20。

## 點樣用

- `/loan`:打開可以直接撳嘅聊天選單
- `/loan repay <XP>`:還一部分(1 點 XP = 0.01 生命上限)
- `/loan repay all`:用手上嘅 XP 盡量還

## 規則

- 借完最少會剩返 2 生命上限(1 粒心)。
- 死亡、登出或者重開 server 都唔會清債。
- XP 計點數,唔係等級,亦唔會多扣。
- 背包滿咗,物品會跌喺腳邊。

## 安裝

- 下載同你 loader 同 Minecraft 版本一樣嘅檔案。
- 多人遊戲只需要 server 裝;單人遊戲就裝喺自己部機。
- 唔需要 Fabric API。

## 設定

喺 `config/emergency_loan.properties` 可以改物品、數量、價錢、XP 比率同最低生命上限。
