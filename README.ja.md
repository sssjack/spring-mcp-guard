# 🛡️ spring-mcp-guard

**既存の Spring Boot 2.7 (Boot 3 on roadmap) アプリケーション向け「デフォルト拒否」の MCP 安全公開。**

[English](README.md) · [简体中文](README.zh-CN.md) · [公式サイト](https://sssjack.github.io/spring-mcp-guard/)

![アーキテクチャ](docs/assets/architecture.svg)

社内システムには既に Controller、ログイン、RBAC があります。AI エージェントは MCP 経由で
それらを呼び出したがります。危険な近道は**全エンドポイントを一括公開**して後から認証を付けること。
spring-mcp-guard はデフォルトを逆転させます。**注釈を付けたものだけ公開**、読み取り専用と
書き込みを区別、既存の権限を再利用、書き込みは人間の確認待ち、全呼び出しを監査ログに記録します。

## なぜ作るのか

- Spring AI の MCP starter はデフォルトで認証なし。セキュリティはアプリ側の責任です。
- springdoc の MCP 統合は当初、全エンドポイントをデフォルト公開していました（後に opt-in 化）。
  現在のラインは Spring Boot 4 向けで、既存の Boot 2.7 システムでは使えません。
- 公式 MCP Java SDK（`io.modelcontextprotocol.sdk:mcp`、2026-12-25 時点で 2.2.1）は
  Java 17+ が必要で、Java 8 / Boot 2.7 の既存資産が除外されます。本プロジェクトは MCP
  プロトコルのサブセット（`initialize` / `ping` / `tools/list` / `tools/call`、JSON-RPC 2.0
  over HTTP）を直接実装し、SDK 依存ゼロ、Java 8 バイトコードで動作します。

## 競合比較

| 機能 | spring-mcp-guard | Spring AI MCP starter | springdoc MCP | api2mcp4j | Kong / Cloudflare MCP ゲートウェイ |
|---|---|---|---|---|---|
| Spring Boot 2.7 / Java 8 既存資産 | ✅ | ❌（Boot 3+/Java 17） | ❌（Boot 4 ライン） | ⚠️ 部分的 | 対象外（ゲートウェイ層） |
| デフォルト拒否ホワイトリスト | ✅ 注釈のみ公開 | ⚠️ 手動登録 | ⚠️ 新版は opt-in | ❌ 自動変換 | ⚠️ ルート単位 |
| アプリ内 RBAC + データ権限の再利用 | ✅ SPI | ❌ 自作 | ❌ | ❌ | ❌（エッジ認証のみ） |
| 書き込み操作の人間確認 | ✅ 内蔵 | ❌ | ❌ | ❌ | ❌ |
| 全呼び出しの監査ログ | ✅ 内蔵 SPI | ❌ | ⚠️（認証情報がマスクされなかった問題あり） | ❌ | ⚠️ ゲートウェイログ |
| tools/list を呼び出し者権限で絞り込み | ✅ | ❌ | ❌ | ❌ | ⚠️ |

比較は 2026-12-25 時点の公開ドキュメントと調査に基づきます。誤りがあれば issue でご指摘ください。

## クイックスタート

starter を追加（ソースからビルド、または [Releases](https://github.com/sssjack/spring-mcp-guard/releases) から jar を取得）：

```xml
<dependency>
  <groupId>io.github.sssjack</groupId>
  <artifactId>spring-mcp-guard-spring-boot-starter</artifactId>
  <version>0.1.0</version>
</dependency>
```

Maven Central 未公開です。先に `mvn install -DskipTests` を一度実行して starter をローカルリポジトリへ入れてください。

エージェントに呼ばせたいメソッドだけに注釈を付けます：

```java
@RestController
public class OrderController {

    @McpExposed(description = "部署の注文を照会",
                readOnly = true, permission = "order:read")
    public List<Order> queryOrders(String department) { /* 既存ロジック */ }

    @McpExposed(description = "注文を返金",
                readOnly = false, permission = "order:refund")
    public String refundOrder(long orderId) { /* 既存ロジック */ }

    // 注釈なし -> MCP クライアントからは永久に見えない
    public String internalAdminStats() { /* ... */ }
}
```

以上で `POST /mcp` が MCP JSON-RPC を提供します。引数名保持のため `-parameters` で
コンパイルしてください（親 POM 設定済み）。

## セキュリティモデル

```mermaid
flowchart LR
  A[AI エージェント] -->|POST /mcp| G[spring-mcp-guard]
  G -->|tools/list| F[権限のあるツールのみ]
  G -->|読み取り呼び出し| R[RBAC チェック] --> M[あなたのメソッド]
  G -->|書き込み呼び出し| P[人間確認待ち] -->|承認| M
  G --> L[監査ログ: 許可/拒否/確認待ち/実行済み/エラー]
```

- **権限 SPI**：`McpPermissionChecker` Bean を差し替えれば Sa-Token / Shiro / Spring Security /
  RuoYi のデータ権限を再利用できます。デフォルトは匿名拒否＋ツール宣言権限必須。
- **プリンシパル SPI**：`McpPrincipalResolver` をログインセッション連携に差し替えてください。
  デフォルトのヘッダー方式（`X-Mcp-Principal`、`X-Mcp-Permissions`）はデモ／信頼できる
  ゲートウェイ配下専用です。
- **確認 SPI**：書き込み呼び出しは `confirmationId` を返し、`mcp:confirm` 権限を持つ人が
  `POST /mcp/confirmations/{id}/approve` を呼ぶまで実行されません。デフォルトはメモリ保存、
  本番では DB 実装に差し替えてください。
- **監査 SPI**：全結果（許可/拒否/確認待ち/承認後実行/却下/エラー）を記録。
  デフォルトはアプリログ、DB/ELK への差し替え可能。
- 無効化：`spring.mcp.guard.enabled=false.
- ヘッダー信頼は**デフォルト無効**（全呼び出し者は匿名＝拒否）。ゲートウェイが認証後にヘッダーを付ける場合のみ `spring.mcp.guard.trust-headers=true` を有効化してください（デモはこの方式）。承認者は依頼者と異なる必要があり、確認待ちは10分で失効します。`

## デモの実行

```bash
# macOS / Linux / Windows（PowerShell / cmd）共通、JDK 8+ 必須
java -jar spring-mcp-guard-demo-0.1.0.jar
```

http://localhost:8080 を開いてください。レスポンシブ UI で、iOS Safari / Android ブラウザから
LAN 経由（`http://<PCのIP>:8080`）でもアクセスできます。iOS/Windows ネイティブアプリはなく、
デモと公式サイトは Web 形式です。ソースからビルドする場合は `mvn package` 後
`examples/demo/target/*.jar` を実行してください。

curl で試す：

```bash
curl -X POST localhost:8080/mcp -H 'Content-Type: application/json' \
  -H 'X-Mcp-Principal: alice' -H 'X-Mcp-Permissions: order:read' \
  -d '{"jsonrpc":"2.0","id":1,"method":"tools/list"}'
```

## 互換性について

- バイトコードは Java 8 対象。Spring Boot 2.7.18 で開発・テスト済み。
- Boot 3：自動構成登録（`AutoConfiguration.imports`）は含みますが、Servlet API が `javax.*`
  から `jakarta.*` へ移行しているため Web クラス 2 つの import 変更が必要です。専用 Boot 3
  モジュールはロードマップ上——未検証のため、そのまま動くと想定しないでください。
- プロトコルはサブセットのみ：resources/prompts/sampling は未対応。Streamable HTTP の
  セッション意味論は簡略化（ステートレス POST）。SSE/stdio はロードマップ項目です。

## ロードマップ

- [ ] Spring Boot 3 / jakarta モジュール（実検証）
- [ ] DB 版の確認・監査実装
- [ ] Sa-Token / Spring Security プリンシパル・リゾルバ例
- [ ] SSE トランスポート、resources と prompts
- [ ] Maven Central への公開

## ライセンス

[MIT](LICENSE)
