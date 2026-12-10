# DragSimQol

> [English](README.md) | **日本語**

Minecraft 26.1.2 向けの Fabric クライアントMOD。DragSim 向けの採掘・戦闘マクロ、スタッフチェック等のアラート、各種表示・QoL機能をまとめたもの。サーバー側への導入は不要。

## 動作環境

- **Minecraft**: 26.1.2
- **Fabric Loader**: 0.19.5 以上
- **Fabric API**: `0.155.3+26.1.2`
- **Java**: 25

## 機能

### Zealot Bot（Dragon's Nest / Bruiser Hideout）

バニラのキー入力経路のみ（生パケット不使用）で動作する、クラスター優先型の Zealot / Bruiser 自動周回ボット。

- **開始/停止**: `G` キー、または `/zealot start` / `/zealot stop`（`/zealot status` で状態確認）
- **武器モード（`Auto` / `Ability (FoT)` / `Death Bow`）**:
  - **Auto**: Weapon Slot のアイテム名・Lore から Death Bow / Shortbow を自動判別して切り替え。
  - **Ability (FoT)**: アイテムの Lore から `Cooldown`・`Mana Cost` を自動読み取りし、自然な右クリック短押し＋3体バウンス優先で攻撃。クールダウン中の近接織り交ぜ（**Melee Weave**）にも対応。
  - **Death Bow (Shortbow)**: 左クリック即射（マナ消費0・バニラ弓引き無し）、Minecraft 厳密弾道計算（初速 `3.0 b/t`・重力・空気抵抗）＋移動標的への偏差エイム＋曲線 LOS 判定＋距離別ヒットボックス許容角＋8バウンス（最大9体）密集優先＋2発ごとのソフトターゲット切替で ping 遅延中の無駄打ちを削減。
- **対象設定**: `Zealot` / `Zealot Bruiser` / 優先対象の `Special Zealot` を個別に ON/OFF 可能。
- **3Dパスファインディング＆ワープ**:
  - 幅を考慮した 3D A* 経路探索・壁/崖/水辺マージン・Jump Boost 到達高度対応の着地安全チェック・空中ウォーターブレーキ。
  - 障害物クリアランス検証付きの **AOTE / AOTV** 自動ワープと、アクションバーのマナ残量監視。
  - **2段階水中脱出**: 岩のせり出しの下から自動で抜け出し、真上ワープ → 水平ワープで安全な内陸へ復帰。
  - Catmull-Rom 3D ホログラフィック経路リボン＆ワープ軌道ビジュアライザー（ON/OFF 可能）。
- **コマンド**: `/zealot mode auto|ability|deathbow`、`/zealot slot <1-9>`、`/zealot warpslot <1-9>`、`/zealot warp on|off`、`/zealot bruiser on|off`、`/zealot melee on|off`、`/zealot bowrange <m>`、`/zealot path on|off`、`/zealot roam on|off`、`/zealot range <m>`、`/zealot speed <dps>`。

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
- Auto Turn / WASD Only モード切替、ルート逸脱チェック、3Dルート表示に対応。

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

## 操作

| 操作 | 既定キー |
| --- | --- |
| Zealot Bot ON/OFF | `G` |
| Route Walker ON/OFF | `H` |
| Mining Bot ON/OFF | `J` |
| 設定 GUI を開く | 未割当（`/zealotgui` でも開ける） |
| 録画モード ON/OFF | 未割当 |
| Bonemerang 連続投擲 | 未割当 |

キーは Minecraft の「操作設定」→「DragSim Macro」カテゴリで変更可能。
設定はすべて GUI から変更でき、`config/dragsimmacro*.json` に自動保存される。

## ビルド

JDK 25 が必要。

```bash
./gradlew build       # build/libs/ に jar を生成
./gradlew test        # JUnit 5 ユニットテストを実行
./gradlew runClient   # 開発用クライアントを起動
```

生成された jar を **Fabric API** と一緒に `.minecraft/mods/` に配置する。

## ライセンス

[CC0 1.0](LICENSE)。同梱フォントおよび参考実装のクレジットは [NOTICE.md](NOTICE.md) を参照。
