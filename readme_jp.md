<div align="center">

<img src="docs/assets/social-preview.png" alt="DragSimQol — Minecraft 26.1.2 向け Fabric クライアントMOD" width="100%" />

# DragSimQol

**DragSim 向け Fabric 26.1.2 クライアント QoL & 自動化MOD**

[![CI](https://img.shields.io/github/actions/workflow/status/gurenchang/DragSimQol/build.yml?branch=main&style=for-the-badge&logo=githubactions&logoColor=white&label=Build)](https://github.com/gurenchang/DragSimQol/actions/workflows/build.yml)
[![Latest Release](https://img.shields.io/github/v/release/gurenchang/DragSimQol?style=for-the-badge&color=8b5cf6&label=Release)](https://github.com/gurenchang/DragSimQol/releases/latest)
[![Downloads](https://img.shields.io/github/downloads/gurenchang/DragSimQol/total?style=for-the-badge&color=38bdf8&label=Downloads)](https://github.com/gurenchang/DragSimQol/releases)
[![Minecraft](https://img.shields.io/badge/Minecraft-26.1.2-22c55e?style=for-the-badge)](https://fabricmc.net/)
[![Fabric](https://img.shields.io/badge/Fabric-0.19.5+-dbd0b4?style=for-the-badge)](https://fabricmc.net/)
[![License](https://img.shields.io/github/license/gurenchang/DragSimQol?style=for-the-badge&color=64748b)](LICENSE)

[English](README.md) | **日本語**

</div>

---

Minecraft 26.1.2 向けの Fabric クライアントMOD。DragSim 向けの採掘・戦闘マクロ、スタッフチェック等のアラート、3Dパスファインド可視化、モダン ESP、各種 QoL 機能をまとめたもの。サーバー側への導入は不要で、操作はすべてバニラのキー入力経路のみを使用します（生パケット送信なし）。

## 導入方法

1. **Minecraft 26.1.2** に **Fabric Loader `0.19.5` 以上** と [**Fabric API**](https://modrinth.com/mod/fabric-api)（`0.155.3+26.1.2`）を導入します。
2. [**GitHub Releases**](https://github.com/gurenchang/DragSimQol/releases/latest) から最新の `DragSimQol-<version>.jar` をダウンロードします。
3. `.minecraft/mods/` に Fabric API と一緒に配置して起動します（**Java 25** が必要）。
4. ゲーム内で `/zealotgui`（または「操作設定 → DragSim Macro」で設定したキー）から設定画面を開きます。

## 機能

### Zealot Bot（Dragon's Nest / Bruiser Hideout）

リプレイ実測データに基づいて設計された、クラスター優先型の Zealot / Bruiser 自動周回ボット。

- **開始/停止**: `G` キー、または `/zealot start` / `/zealot stop`（`/zealot status` で状態確認）
- **武器モード（`Auto` / `Ability (FoT)` / `Death Bow`）**:
  - **Auto**: Weapon Slot のアイテム名・Lore から Death Bow / Shortbow を自動判別して切り替え。
  - **Ability (FoT)**: アイテム Lore から `Cooldown`・`Mana Cost` を自動読み取りし、自然な右クリック短押し＋3体バウンス優先で攻撃。クールダウン中の近接織り交ぜ（**Melee Weave**）にも対応。
  - **Death Bow (Shortbow)**: 左クリック即射（マナ消費0・バニラ弓引き無し）、Minecraft 厳密弾道計算（初速 `3.0 b/t`・重力 `0.05`・空気抵抗 `0.99`）＋移動標的への偏差エイム＋曲線 LOS 判定＋距離別ヒットボックス許容角＋8バウンス（最大9体）密集優先＋2発ごとのソフトターゲット切替で ping 遅延中の無駄打ちを削減。
- **対象設定**: `Zealot` / `Zealot Bruiser` / 優先対象の `Special Zealot` を個別に ON/OFF 可能。
- **3Dパスファインディング＆ワープ・水中脱出**:
  - 幅を考慮した **3D A\*** 経路探索・壁/崖/水辺マージン・Jump Boost 到達高度対応の着地安全チェック・空中ウォーターブレーキ。
  - 障害物クリアランス検証付きの **AOTE / AOTV** 自動ワープと、アクションバーのマナ残量監視。
  - **2段階水中脱出**: 岩のせり出しの下から自動で抜け出し、真上ワープ → 水平ワープで安全な内陸へ復帰。
  - **3D ホログラフィック経路表示**: Catmull-Rom 経路リボン・流れる方向シェブロン・段差マーカー・放物線ワープ軌道を表示（ON/OFF 可能）。
- **入力の人間化**: 滑らかな曲線エイム＋手ぶれ＋マウス感度刻み、`toggleSprint: true` 対応、2〜5 tick ジャンプ保持、WASD ヒステリシス。

### Mining Bot（その場で採掘）

立ち止まったまま、バニラのリーチ内にある対象ブロックを順番に向いて掘る。
対象: `Obsidian` / `Crying Obsidian` / `Large Amethyst Bud`（下向き・水没なしのみ）/ `Amethyst Block`。

- **開始/停止**: `J` キー、または `/miningbot start` / `/miningbot stop`（旧名 `/obsidian` も使用可）
- 対象ブロックが読み込み済み・可視・遮蔽なし・リーチ内のときのみ動作。
- 滑らかな曲線回転・ブロック内の照準揺らぎ（Aim Drift）・手ぶれ（Hand Tremor）・マウス感度刻みへの丸めに対応。
- ドリルアビリティ発動と燃料補給の自動化、採掘効率を表示する HUD 付き。

### Route Walker（ルート巡回採掘）

保存したウェイポイントルートを周回しながら End Stone を採掘する。

- **開始/停止**: `H` キー
- **ルート編集**: GUI、または `/mining route add|remove|clear|list|show`（`/routewalker` も同じ）。
- Auto Turn / WASD Only モード切替、ルート逸脱チェック、`toggleSprint` 対応、3Dルート表示に対応。

### 戦闘補助ユーティリティ

- **Auto Clicker**: GUI で ON にすると、左クリック長押し中に最低〜最大 CPS のランダム速度で連打（バニラ入力経路のみ使用）。ブロック照準中は自動停止する `Break Blocks` 設定付き。他のマクロ動作中は自動休止。
- **Bonemerang Throw**: ホットキー1回でホットバー内の全 Bonemerang を左から順に指定 tick 間隔で投げ、指定スロットへ戻す。

### アラート・安全機能

マクロ動作中の異常をデスクトップ通知・画面の赤フラッシュ・トーストで通知:

- 近くのプレイヤー、チャットでの名前言及・DM
- スタッフチェックのメッセージ、マクロ中に開かれたサーバー GUI
- サーバーによる強制 TP（マクロ自身の AOTE/AOTV ワープを除く）・視点回転・スロット/手持ち変更・ダメージなしノックバック
- 周囲へのエンティティ出現（`/spawnlog` で履歴確認）、周囲のブロック変化、有害エフェクト、被ダメージ、ワールド移動

### 表示・その他

- **モダン Zealot ESP**（`Off` / `Modern` / `Minimal`）: 補間付き3D枠＋HP/距離タグ表示。
- **Dragon Spawn Timer**: 召喚フレームと出現イベントに連動するカウントダウン表示。
- **採掘スポットウェイポイント**・**ターゲットブロックハイライト**。
- **フルブライト**、**ブロック破壊/ヒットパーティクル非表示**、手動停止時に視点が自然に減速する **Stop Inertia**。
- クライアント限定のマントと China Hat 表示。
- **録画モード（Recording / Stealth Mode）**: HUD・ESP・経路表示・トースト・チャット通知など MOD 由来の画面表示をすべて非表示にしたまま、マクロとアラートのみ裏で稼働継続。

## 操作・コマンド

| 操作 | 既定キー | コマンド |
| --- | --- | --- |
| Zealot Bot ON/OFF | `G` | `/zealot start` · `/zealot stop` · `/zealot status` |
| Route Walker ON/OFF | `H` | `/mining route ...` · `/routewalker ...` |
| Mining Bot ON/OFF | `J` | `/miningbot start` · `/miningbot stop` |
| 設定 GUI を開く | 未割当 | `/zealotgui` |
| 録画モード ON/OFF | 未割当 | — |
| Bonemerang 連続投擲 | 未割当 | — |
| 出現エンティティ履歴 | — | `/spawnlog` |

<details>
<summary><b><code>/zealot</code> サブコマンド一覧</b></summary>

- `/zealot mode auto|ability|deathbow` — 武器モード切替
- `/zealot slot <1-9>` — メイン武器スロット設定
- `/zealot warpslot <1-9>` — ワープ剣スロット設定
- `/zealot warp on|off` — AOTE/AOTV 自動ワープ ON/OFF
- `/zealot bruiser on|off` — Zealot Bruiser 対象 ON/OFF
- `/zealot melee on|off` — Melee Weave（Ability モード時）ON/OFF
- `/zealot bowrange <12-48>` — Death Bow 射程設定
- `/zealot path on|off` — 3D 経路ビジュアライザー ON/OFF
- `/zealot roam on|off` — アリーナ自動巡回 ON/OFF
- `/zealot range <20-80>` — 索敵距離設定
- `/zealot speed <80-540>` — 基準カメラ旋回速度（deg/s）

</details>

キーは Minecraft の「操作設定 → DragSim Macro」カテゴリで変更可能。設定はすべて GUI から変更でき、`config/dragsimmacro*.json` に自動保存されます。

## ソースからビルド

**JDK 25** が必要です。

```bash
./gradlew build       # build/libs/ に jar を生成し、全339件のユニットテストを実行
./gradlew test        # JUnit 5 ユニットテストを実行
./gradlew runClient   # 開発用クライアントを起動
```

## ライセンス

[CC0 1.0](LICENSE)。同梱フォントおよび参考実装のクレジットは [NOTICE.md](NOTICE.md) を参照。
