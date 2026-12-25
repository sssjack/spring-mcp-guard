# 🛡️ spring-mcp-guard

[![CI](https://github.com/sssjack/spring-mcp-guard/actions/workflows/ci.yml/badge.svg)](https://github.com/sssjack/spring-mcp-guard/actions/workflows/ci.yml)
[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)
[![Release](https://img.shields.io/github/v/release/sssjack/spring-mcp-guard)](https://github.com/sssjack/spring-mcp-guard/releases)

**既存の Spring Boot 2.7 (Boot 3 on roadmap) アプリケーション向け「デフォルト拒否」の MCP 安全公開。**

[English](README.md) · [简体中文](README.zh-CN.md) · [公式サイト](https://sssjack.github.io/spring-mcp-guard/)

> **1分でデモ実行：** [spring-mcp-guard-demo-0.2.0.jar](https://github.com/sssjack/spring-mcp-guard/releases/download/v0.2.0/spring-mcp-guard-demo-0.2.0.jar) をダウンロードし、`java -jar spring-mcp-guard-demo-0.2.0.jar`（JDK 8+）を実行して http://localhost:8080 を開く

![アーキテクチャ](docs/assets/architecture.svg)

社内システムには既に Controller、ログイン、RBAC があります。AI エージェントは MCP 経由で
それらを呼び出したがります。危険な近道は**全エンドポイントを一括公開**して後から認証を付けること。
spring-mcp-guard はデフォルトを逆転させます。**注釈を付けたものだけ公開**、読み取り専用と
書き込みを区別、既存の権限を再利用、書き込みは二人目の確認待ち、全 `tools/call` の結果を
監査ログに記録します。

## なぜ作るのか

- Spring AI の MCP starter はデフォルトで認証なし。セキュリティはアプリ側の責任です。
- springdoc の MCP 統合は現在 opt-in 化され Dashboard もありますが、現在のラインは
  Spring Boot 4 向けで、既存の Boot 2.7 システムでは使えません（下の比較参照）。
- 公式 MCP Java SDK（`io.modelcontextprotocol.sdk:mcp`、2026-12-25 時点で 2.2.1）は
  Java 17+ が必要で、Java 8 / Boot 2.7 の既存資産が除外されます。本プロジェクトは MCP
  プロトコルのサブセット（`initialize` / `ping` / `tools/list` / `tools/call`、JSON-RPC 2.0
  over HTTP）を直接実装し、SDK 依存ゼロ、Java 8 バイトコードで動作します。

**本プロジェクトの違い：** Boot 2.7 / Java 8 の既存資産向けに作られ、`tools/list` と
全呼び出しを**アプリ内 RBAC** で絞り込み、書き込みには**二人確認**を必須とします。
承認者は依頼者と異なる人物で、`mcp:confirm` とツール自体の権限の**両方**が必要です。

## 競合比較

| 機能 | spring-mcp-guard | Spring AI MCP starter | springdoc MCP | api2mcp4j | Kong / Cloudflare MCP ゲートウェイ |
|---|---|---|---|---|---|
| Spring Boot 2.7 / Java 8 既存資産 | ✅ | ❌（Boot 3+/Java 17） | ❌（Boot 4 ライン） | ❌（Java 17 / Boot 4 必須、Boot 2.7 非対応） | 対象外（ゲートウェイ層） |
| デフォルト拒否ホワイトリスト | ✅ 注釈のみ公開 | ⚠️ 手動登録 | ✅ opt-in | ❌ 自動変換 | ⚠️ ルート単位 |
| tools/list を呼び出し者権限で絞り込み | ✅ アプリ内 RBAC | ❌ | ❌ アプリ内 RBAC なし | ❌ | ⚠️ エッジのみ |
| アプリ内 RBAC + データ権限の再利用 | ✅ SPI | ❌ 自作 | ❌ | ❌ | ❌（エッジ認証のみ） |
| 書き込み操作の人間確認 | ✅ 二人確認（承認者≠依頼者、二重権限） | ❌ | ⚠️ mutating はデフォルト承認必須だが自己承認可能 | ❌ | ❌ |
| 監査ログ | ✅ 全 `tools/call` の結果、SPI | ❌ | ✅ 構造化・マスキング済み監査 | ❌ | ⚠️ ゲートウェイログ |

比較は 2026-12-25 時点の公開ドキュメントと調査に基づきます。誤りがあれば issue でご指摘ください。

## クイックスタート

> ⚠️ **Maven Central 未公開です。** 下記の座標は現時点では Central から解決できません。
> 先に starter をローカルリポジトリへインストールしてください（または
> [Releases](https://github.com/sssjack/spring-mcp-guard/releases) から starter jar を取得し、
> 下記の `install:install-file` で入れてください）。Central 公開はロードマップ上です。

```bash
git clone https://github.com/sssjack/spring-mcp-guard.git && cd spring-mcp-guard && mvn install -DskipTests
```

次にアプリへ starter を追加します。アプリには `spring-boot-starter-web` が必要です
（starter は Spring MVC/Jackson を推移的に持ち込みますが、組み込み Servlet コンテナは含みません）：

```xml
<dependency>
  <groupId>io.github.sssjack</groupId>
  <artifactId>spring-mcp-guard-spring-boot-starter</artifactId>
  <version>0.2.0</version>
</dependency>
```

```groovy
// Gradle（同じくローカル install 済み、または社内リポジトリへ公開済みの場合）
implementation 'io.github.sssjack:spring-mcp-guard-spring-boot-starter:0.2.0'
```

ソースビルドせず Release jar をインストールする場合：

```bash
mvn install:install-file -Dfile=spring-mcp-guard-spring-boot-starter-0.2.0.jar \
  -DgroupId=io.github.sssjack -DartifactId=spring-mcp-guard-spring-boot-starter \
  -Dversion=0.2.0 -Dpackaging=jar
```

検証済み JDK 範囲：CI は **JDK 8 と JDK 17** でビルドとテストを実行します
（バイトコード対象 1.8、Spring Boot 2.7.18）。他の JDK でも動く見込みですが CI 未検証です。

引数名をツールスキーマに使うため、アプリは `-parameters` でコンパイルしてください
（本プロジェクトの親 POM は設定済み。あなたのプロジェクトにも必要です）：

```xml
<!-- Maven、あなたのプロジェクトの pom.xml -->
<plugin>
  <groupId>org.apache.maven.plugins</groupId>
  <artifactId>maven-compiler-plugin</artifactId>
  <configuration><parameters>true</parameters></configuration>
</plugin>
```

```groovy
// Gradle、あなたのプロジェクトの build.gradle
tasks.withType(JavaCompile).configureEach { options.compilerArgs << '-parameters' }
```

エージェントに呼ばせたいメソッドだけに注釈を付けます。`@RestController`/`@Controller`
**および `@Service` Bean** のメソッドに注釈でき、`@McpParam` でパラメータの説明や
`required = false` を指定できます（パラメータはデフォルト必須・非 null。
`Optional<T>` は常に任意）：

```java
import io.github.sssjack.mcpguard.annotation.McpExposed;
import io.github.sssjack.mcpguard.annotation.McpParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
public class OrderController {

    @McpExposed(description = "部署の注文を照会",
                readOnly = true, permission = "order:read")
    public List<Order> queryOrders(
            @McpParam(description = "部署名。例: sales") String department) {
        /* 既存ロジック */
    }

    @McpExposed(description = "注文を返金",
                readOnly = false, permission = "order:refund")
    public String refundOrder(long orderId) { /* 既存ロジック */ }

    // 注釈なし -> MCP クライアントからは永久に見えない
    public String internalAdminStats() { /* ... */ }
}
```

### ID 連携（必須——デフォルトは全拒否）

初期状態では全呼び出し者が匿名で拒否されます。どちらか一方を選んでください：

**(a) ローカル試用のみ：** ID ヘッダーを信頼します。

```properties
# ⚠️ ローカルデモ専用。アプリに到達できる誰もがこのヘッダーを偽造し、
# 任意のユーザー・任意の権限になれます。共有/本番環境では、認証後に
# ヘッダーを除去・再設定する信頼できるゲートウェイ配下以外で有効化しないでください。
spring.mcp.guard.trust-headers=true
```

呼び出し側は `X-Mcp-Principal: alice` と `X-Mcp-Permissions: order:read,order:refund` を送ります。

**(b) 本番：** 既存ログインに基づく `McpPrincipalResolver` Bean を1つ登録します。
下記は Spring Security の `SecurityContext` を読む例です。セッション方式では
`request.getSession()` からユーザー ID と権限を取ってください。コンパイル検証済みの
Sa-Token 版と Spring Security 版が [`examples/identity-examples`](examples/identity-examples) にあります。

```java
import io.github.sssjack.mcpguard.core.McpPrincipal;
import io.github.sssjack.mcpguard.spi.McpPrincipalResolver;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import javax.servlet.http.HttpServletRequest;
import java.util.HashSet;
import java.util.Set;

@Component
public class SecurityMcpPrincipalResolver implements McpPrincipalResolver {

    @Override
    public McpPrincipal resolve(HttpServletRequest request) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated()
                || auth instanceof AnonymousAuthenticationToken) {
            return McpPrincipal.anonymous();
        }
        Set<String> permissions = new HashSet<String>();
        for (GrantedAuthority authority : auth.getAuthorities()) {
            if (authority.getAuthority() != null) {
                permissions.add(authority.getAuthority());
            }
        }
        return new McpPrincipal(auth.getName(), permissions);
    }
}
```

以上で `POST /mcp` が MCP JSON-RPC を提供します。

### curl で試す（デモ、ヘッダー信頼モード）

> Windows 注意：PowerShell では `curl` は `Invoke-WebRequest` のエイリアスのため、
> 下記の引用はそのまま動きません。`curl.exe`（Windows 10+ 同梱）か Git Bash を使ってください。

1. `tools/list`——alice が使えるツールだけが列挙されます：

```bash
curl -X POST localhost:8080/mcp -H 'Content-Type: application/json' \
  -H 'X-Mcp-Principal: alice' -H 'X-Mcp-Permissions: order:read,order:refund' \
  -d '{"jsonrpc":"2.0","id":1,"method":"tools/list"}'
```

期待される出力（抜粋）：

```json
{"jsonrpc":"2.0","id":1,"result":{"tools":[
  {"name":"queryOrders","description":"Query orders of one department (read-only)",
   "inputSchema":{"type":"object","properties":{"department":{"type":"string"}},
                  "required":["department"],"additionalProperties":false},
   "annotations":{"readOnlyHint":true}},
  {"name":"refundOrder","description":"Refund one order (write, needs human confirmation)",
   "inputSchema":{"type":"object","properties":{"orderId":{"type":"integer"}},
                  "required":["orderId"],"additionalProperties":false},
   "annotations":{"readOnlyHint":false}}]}}
```

2. 書き込みツールの `tools/call`——**すぐには実行されず**、`confirmationId` が返ります：

```bash
curl -X POST localhost:8080/mcp -H 'Content-Type: application/json' \
  -H 'X-Mcp-Principal: alice' -H 'X-Mcp-Permissions: order:read,order:refund' \
  -d '{"jsonrpc":"2.0","id":2,"method":"tools/call",
       "params":{"name":"refundOrder","arguments":{"orderId":1001}}}'
```

期待される出力：

```json
{"jsonrpc":"2.0","id":2,"result":{
  "content":[{"type":"text",
    "text":"Write operation requires human confirmation. confirmationId=<id>"}],
  "isError":false,"confirmationId":"<id>","status":"pending"}}
```

3. **別の人物**が承認します。承認者は `mcp:confirm` とツール自体の権限
（ここでは `order:refund`）の**両方**が必要で、alice の自己承認は拒否されます：

```bash
curl -X POST localhost:8080/mcp/confirmations/<id>/approve \
  -H 'Content-Type: application/json' -d '{}' \
  -H 'X-Mcp-Principal: bob' -H 'X-Mcp-Permissions: mcp:confirm,order:refund'
```

期待される出力：

```json
{"content":[{"type":"text","text":"Order 1001 refunded"}],"isError":false}
```

## 設定

全プロパティは `spring.mcp.guard` 配下です（IDE 補完メタデータは starter jar に同梱）：

| プロパティ | デフォルト | 意味 |
|---|---|---|
| `spring.mcp.guard.enabled` | `true` | マスタースイッチ。`false` で MCP エンドポイント/スキャンを登録しません。 |
| `spring.mcp.guard.trust-headers` | `false` | `X-Mcp-Principal`/`X-Mcp-Permissions` ヘッダーを信頼。デモ/信頼ゲートウェイ専用（上記警告）。 |
| `spring.mcp.guard.max-body-bytes` | `262144`（256 KB） | `POST /mcp` リクエストボディ上限。超過はディスパッチ前に拒否。 |
| `spring.mcp.guard.max-arguments-bytes` | `65536`（64 KB） | `tools/call` の arguments オブジェクト上限。 |
| `spring.mcp.guard.max-result-bytes` | `262144`（256 KB） | クライアントへ返すツール結果の上限。サイズ制限であり**マスキングではありません**。 |
| `spring.mcp.guard.rate-limit-per-minute` | `300` | プリンシパル毎の毎分 `tools/call` 上限。`0` で無効化。 |
| `spring.mcp.guard.disabled-tools` | *（空）* | カンマ区切りのツール名を実行時に無効化：`tools/list` 非表示、`tools/call` 拒否。注釈を変えずに止める緊急スイッチ。 |

## エンドポイント

| エンドポイント | 呼び出し可能者 | 用途 |
|---|---|---|
| `POST /mcp` | 認証済みプリンシパル | MCP JSON-RPC：`initialize` / `ping` / `tools/list`（呼び出し者権限で絞り込み）/ `tools/call`（ツール権限チェック、書き込みは `confirmationId` を返す）。 |
| `GET /mcp/confirmations` | `mcp:confirm` | 承認待ち書き込み呼び出しの一覧。 |
| `GET /mcp/confirmations/{id}` | `mcp:confirm` **かつ**ツール自体の権限 | 承認者向け詳細（ツール、依頼者、引数）。 |
| `POST /mcp/confirmations/{id}/approve` | `mcp:confirm` **かつ**ツール自体の権限、承認者≠依頼者 | 保留中の書き込みを実行。 |
| `POST /mcp/confirmations/{id}/reject` | `mcp:confirm` **かつ**ツール自体の権限、承認者≠依頼者 | 保留中の書き込みを破棄。 |
| `GET /mcp/audit` | `mcp:confirm` | 直近の監査イベント照会（範囲は下記）。 |

確認待ちは10分で失効します。デフォルトの確認ストアはメモリ内です。
本番/複数インスタンスでは DB 版 `McpConfirmationService` Bean に差し替えてください。

## セキュリティモデル

```mermaid
flowchart LR
  A[AI エージェント] -->|POST /mcp| G[spring-mcp-guard]
  G -->|tools/list| F[権限のあるツールのみ]
  G -->|読み取り呼び出し| R[RBAC チェック] --> M[あなたのメソッド]
  G -->|書き込み呼び出し| P[人間確認待ち] -->|二人目が承認| M
  G --> L[監査: 許可/拒否/確認待ち/実行済み/却下/エラー]
```

- **権限 SPI**：`McpPermissionChecker` Bean を差し替えれば Sa-Token / Shiro /
  Spring Security / RuoYi のデータ権限を再利用できます。デフォルトは匿名拒否＋
  ツール宣言権限必須。`@McpExposed` には必ず `permission` を宣言してください
  （空は拒否、fail-closed）。
- **プリンシパル SPI**：`McpPrincipalResolver` をログインセッション連携に
  差し替えてください（クイックスタート参照）。ヘッダー信頼はデフォルト無効です。
- **二人確認**：書き込みは、承認者が（1）依頼者本人ではなく、（2）`mcp:confirm`
  とツール自体の権限の**両方**を持つ場合のみ実行されます。片方だけでは
  詳細/承認/却下のいずれも不可です。
- **依頼者権限のスナップショット**：保留中の呼び出しには依頼時点の依頼者権限が
  保存され、承認時にそのスナップショットで再チェックされます。保留中に権限が
  剥奪され得て、剥奪を即時反映したい場合は `McpPrincipalDirectory` Bean を
  提供し、現在の権限で再チェックさせてください。削除/無効化されたアカウントは
  `Optional.empty()`（「不明、スナップショットへフォールバック」の意味）ではなく、
  権限なしプリンシパルを返してください。
- **実行コンテキスト——業務コードが「現在のユーザー」に依存する前に必読。**
  承認済み書き込みは*承認者*の HTTP リクエストスレッドで実行されるため、
  Spring Security の `SecurityContext`、Sa-Token のログインコンテキスト、
  セッション属性などの ThreadLocal 状態は承認者を反映します
  （Web ログインを経ない読み取り呼び出しでは存在しない場合も）。
  **元の依頼者ではありません。** 業務メソッドがこうした状態を読む場合は
  `McpExecutionContext` SPI を実装してください。`before(principal, tool)` には
  *依頼者*のプリンシパルが渡される（承認済み書き込みでも同様）ので、そこから
  ログイン/テナント/データ権限コンテキストを構築し、`after()`
  （常に `finally` で呼ばれる）でクリアします。データ権限/所有権チェックは
  Web フレームワークの「現在のユーザー」ではなく、このプリンシパルに対して
  書いてください。
- **mass assignment / 戻り値の衛生**：ツール引数はメソッド引数/DTO フィールドへ
  バインドされるため、エージェントは公開した全フィールドを設定できます。
  狭い入力 DTO を使い、メソッド内で所有権とデータ権限を検証し、JPA エンティティへ
  直接バインドしないでください。逆に、戻り値は秘密情報/PII を除いた DTO に
  してください。`max-result-bytes` はサイズ制限のみでマスキングはしません。
- **監査範囲**：監査ログは全 `tools/call` の結果
  （許可/拒否/確認待ち/承認後実行/却下/エラー）を記録し、`GET /mcp/audit` で
  照会できます。一般的な HTTP アクセスログではなく、`initialize`/`ping`/
  `tools/list` と確認閲覧は範囲外です。デフォルトは `McpAuditLogger` SPI 経由で
  アプリログへ出力。DB/ELK への差し替え可能です。
- 無効化：`spring.mcp.guard.enabled=false`。

## Sa-Token / RuoYi 式権限コード連携

Sa-Token と RuoYi 式コード（`system:user:list`、`order:refund` など）を既に使う
システムでは、翻訳層は不要です。`@McpExposed(permission = "...")` に同じコードを
宣言し、resolver から同じコードを返してください。MCP クライアントは Web フロントと
同様に `sa-token.token-name`（デフォルト `satoken`）ヘッダーで token を送り、
Sa-Token のフィルターがリクエストコンテキストを束縛して
`StpUtil.getPermissionList()` が呼び出し者のコードを返します。承認者には
`mcp:confirm`（RBAC テーブルへ権限コードとして追加）とツール自体のコードの
両方を付与してください。コンパイル検証済み例：
[`examples/identity-examples`](examples/identity-examples)
（`cn.dev33:sa-token-spring-boot-starter:1.46.0`、Java 8 バイトコード、Boot 2.7.18 対応）。
上記の実行コンテキスト警告に注意：承認済み書き込み内では `StpUtil` は承認者を
反映するため、業務コードが `StpUtil` を読む場合は
`McpExecutionContext.before(...)` で依頼者のログインコンテキストを再構築してください。

## デモの実行

各 [GitHub Release](https://github.com/sssjack/spring-mcp-guard/releases) には次が含まれます：

- `spring-mcp-guard-demo-0.2.0.jar`——実行可能デモ（JDK 8+）：
  [直接ダウンロード](https://github.com/sssjack/spring-mcp-guard/releases/download/v0.2.0/spring-mcp-guard-demo-0.2.0.jar)
- `spring-mcp-guard-spring-boot-starter-0.2.0.jar`——starter（`install:install-file` 用）
- `spring-mcp-guard-0.2.0.zip`——両 jar + `run-demo.sh` / `run-demo.bat` + 三言語 README + LICENSE
- `spring-mcp-guard-0.2.0.sha256`——チェックサム

```bash
# 解凍後（スクリプトは自身の場所から jar を探し、java を確認し、URL を表示します）：
./run-demo.sh        # macOS / Linux
run-demo.bat         # Windows（ダブルクリック可）
# または直接、どの OS でも：
java -jar spring-mcp-guard-demo-0.2.0.jar
```

http://localhost:8080 を開いてください。レスポンシブ UI で、iOS Safari / Android
ブラウザから LAN 経由（`http://<PCのIP>:8080`）でもアクセスできます。ポート 8080 が
使用中と表示されたら、他プロセスを止めるか `--server.port=8081` で変更してください。
iOS/Windows ネイティブアプリはなく、デモと公式サイトは Web 形式です。
ソースからビルドする場合は `mvn package` 後 `examples/demo/target/*.jar` を実行してください。

## 互換性について

- バイトコードは Java 8 対象。Spring Boot 2.7.18 で開発・テスト済み、CI は JDK 8 と 17 を検証。
- Boot 3：自動構成登録（`AutoConfiguration.imports`）は含みますが、Servlet API が `javax.*`
  から `jakarta.*` へ移行しているため Web クラス 2 つの import 変更が必要です。専用 Boot 3
  モジュールはロードマップ上——未検証のため、そのまま動くと想定しないでください。
- プロトコルはサブセットのみ：resources/prompts/sampling は未対応。Streamable HTTP の
  セッション意味論は簡略化（ステートレス POST）。SSE/stdio はロードマップ項目です。

## ロードマップ

- [ ] Spring Boot 3 / jakarta モジュール（実検証）
- [ ] DB 版の確認・監査実装
- [x] Sa-Token / Spring Security プリンシパル・リゾルバ例（`examples/identity-examples`）
- [ ] SSE トランスポート、resources と prompts
- [ ] Maven Central への公開（メンテナのアカウント設定待ち）

## ライセンス

[MIT](LICENSE)
