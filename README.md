# Emergency Loan 緊急借貸

Minecraft mod:冇工具、冇材料嗰陣,用**生命上限**做抵押借物資,之後用 **XP** 贖回。

| 指令 | 借到 | 生命上限 | 贖回要 |
|---|---|---|---|
| `/loan borrow pickaxe` | 鐵鎬 ×1 | −3 | 300 XP |
| `/loan borrow axe` | 鐵斧 ×1 | −3 | 300 XP |
| `/loan borrow wood` | 橡木材 ×64 | −2 | 200 XP |
| `/loan borrow dirt` | 泥土 ×64 | −1 | 100 XP |

- `/loan`:打開選單,可以直接撳 **[借]** 同 **[全部還清]**
- `/loan repay <XP>`:還一部分,1 點 XP = 0.01 生命上限
- `/loan repay all`:用手上嘅 XP 盡量還

1 生命上限 = 1 HP = 半粒心,預設玩家有 20。

## 規則

- 借完最少要剩返 2 生命上限(1 粒心),所以最多欠 18。
- 死亡、重新登入、重開 server 都**唔會**清走債務。
- 只扣實際用到嘅 XP,唔會多扣。XP 係計**點數**,唔係等級。
- 背包滿咗,物品會跌喺腳邊。
- 裝備同藥水額外加嘅生命上限唔可以用嚟抵押。

## 安裝

1. 喺 [`dist/`](dist) 揀同你 **loader + Minecraft 版本**一樣嘅 jar,例如 `emergency-loan-1.0.0+fabric-1.20.1.jar`。
2. 放入 `mods/`。

唔使 Fabric API。多人遊戲只需要 server 裝;單人遊戲就裝喺自己部機。

| Loader | 版本 |
|---|---|
| Fabric | 1.14 – 26.4.1,全部 48 個正式版 |
| Forge | 1.7.10、1.8、1.8.8、1.8.9、1.9、1.9.4、1.10、1.10.2、1.11、1.11.2、1.12 – 1.12.2、1.13.2、1.14.2 – 26.4.1(Forge 冇出過 1.16、1.17、1.20.5、1.21.2) |
| NeoForge | 1.20.2 – 26.4.1 |

共 132 個 jar,每個都喺對應版本嘅真 server 上完整測試過。Forge 1.16.1 – 1.16.4 本身喺 Java 8u321 或以上會 crash(同呢個 mod 無關),要用較舊嘅 Java 8。

## 設定

第一次開遊戲會產生 `config/emergency_loan.properties`:

```properties
language=zh_tw
health_per_xp=0.01
min_max_health=2
offer.pickaxe=minecraft:iron_pickaxe,1,3
offer.axe=minecraft:iron_axe,1,3
offer.wood=minecraft:oak_planks,64,2
offer.dirt=minecraft:dirt,64,1
```

- `offer.<名>=<物品 ID>,<數量>,<生命上限>`,可以自由加減。想「木材」係原木就改做 `minecraft:oak_log`(1.12.2 或以前係 `minecraft:log`)。
- 改完重開遊戲;1.16 或以上亦可以用 `/reload`。
- 英文介面:`language=en_us`。

## 平衡分析

**原本數值可以玩,而且冇得靠佢賺,但前期偏狠、後期偏易。**

| 還款 | XP | 大約等於(每隻殭屍 5 XP) |
|---|---|---|
| 泥土 | 100 | 20 隻 |
| 木材 | 200 | 40 隻 |
| 鐵鎬或鐵斧 | 300 | 60 隻,或者一次 30 級附魔(30 級跌到 27 級 = 306 XP) |
| 借盡 18 | 1800 | 360 隻,大約 33 級 |

- **冇漏洞**:贖回成本遠高過物品本身價值,有下限,死亡又唔會清債。
- **鐵工具合理**:3 粒鐵換 1.5 粒心,係真正「救急」嘅代價。
- **木材同泥土偏貴**:64 木材只係 16 條原木,幾分鐘就斬到,但要打 40 隻殭屍先還到。
- **後期太平**:有刷怪塔嘅話,1800 XP 好快有,懲罰接近消失。

想更平衡,可以試呢組(預設仍然係你原本嘅數值):

```properties
health_per_xp=0.02
offer.pickaxe=minecraft:iron_pickaxe,1,3
offer.axe=minecraft:iron_axe,1,3
offer.wood=minecraft:oak_planks,64,1
offer.dirt=minecraft:dirt,64,0.5
```

即係鐵工具 150 XP、木材 50 XP、泥土 25 XP。如果 server 有刷怪塔,就保留 `health_per_xp=0.01`。

1.7.10 嘅升級曲線唔同(30 級只需 825 XP),但 mod 計點數,所以贖回價一樣。

## 自己建置

需要 Linux x64 同 Python 3.10+;JDK 同各版本 server 會自動下載到 `.cache/`(全部版本大約要 40 GB)。

```bash
python3 tools/build.py fabric-1.20.1
```

唔加參數就 build 全部,只寫 `forge` 就 build 一個 loader。

測試會開真 server,用 bot 行一次「借 → 到下限 → 還 → 死亡 → 重開 server → 還清 → 背包滿」。26.2 或以上未有 bot 支援,改用 server 內嘅模擬玩家,要先 build 測試 mod:

```bash
npm install --prefix test
```

```bash
python3 tools/build.py --harness
```

```bash
node test/run.js fabric-1.20.1
```

源碼:`src/modern`(1.13.2 或以上)、`src/legacy`(1.7.10 – 1.12.2)、`src/common`(設定檔)。版本差異用 `//#if MC >= 11900` 處理。

MIT License
