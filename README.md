# Project Consult AI

面向开发、实施与测试团队的企业级源码工程 AI 咨询平台。支持多模型接入（OpenAI / Anthropic / Gemini）、Git（含 Submodule 递归同步）/ Zip / 宿主机只读目录工程接入、基于 `ripgrep` 与只读沙箱的代码探索 Agent，以及工程级全局 Prompt 与可配置的代码位置权限控制。

## 核心能力

- **多模型配置与连通性测试**：支持 OpenAI Compatible、Anthropic Messages、Google Gemini 三类协议，API Key 使用 AES-256-GCM 加密存储并严格脱敏展示。
- **多种工程接入方式**：
  - **Git 仓库**：支持 `http(s)://` 仓库与同源凭证隔离，自动校验 `.gitmodules` 路径/协议安全性并进行 Submodule 浅克隆递归同步。新建或编辑 Git 工程时，可在「子模块分支」按相对工程根目录的路径指定远端分支，例如主仓库使用 `master`，子模块 `libs/common` 使用 `release/2.x`。编辑后点击「刷新」同步。移除分支配置后再刷新，该模块恢复到父仓库锁定的提交。
  - **Zip 压缩包**：两遍扫描防御 Zip-Slip、符号链接穿越与解压炸弹（默认上限 200MB）。
  - **宿主机只读目录（可选）**：通过 `HOST_PROJECTS_ROOT` 显式挂载只读目录，不修改宿主机源码。
- **工程级全局 Prompt & 代码位置权限**：
  - 每个工程可独立配置全局输出约束 Prompt（`system_prompt`）。
  - 可配置代码位置可见性（`ADMIN_ONLY` 默认仅管理员可见 / `ALL` 全员可见），对普通用户自动屏蔽源码定位、预览抽屉与工具路径。
- **流式问答与可追溯轨迹**：SSE 实时推送回答与 `list_dir` / `search_code` / `read_file` 工具执行轨迹，默认收起思考过程，支持随时停止生成与并发锁保护。
- **账户与调用审计**：基于 JWT + `token_version` 的会话管理与禁用/改密即时失效，支持按用户、工程、模型、状态与时间范围检索 LLM 调用日志。

## 技术栈

- **后端**：Java 21 + Spring Boot 3.4 + Spring Security + Spring JDBC + PostgreSQL 16 + Flyway + LangChain4j + JGit + `ripgrep`
- **前端**：Vue 3 + TypeScript + Vite 6 + Element Plus + Pinia + markdown-it + highlight.js

## 快速启动（Docker Compose）

### 1. 准备环境变量

```bash
cp .env.example .env
```

编辑 `.env` 并修改关键配置：

```bash
# 生成 32 字节 Base64 AES 密钥（务必妥善备份 .env，丢失后已加密的模型/Git 密钥无法解密）
openssl rand -base64 32

# 生成独立 JWT 签名密钥（至少 32 字符）
openssl rand -base64 48
```

常用配置项说明（详见 [`.env.example`](.env.example)）：

| 变量 | 说明 | 默认值 |
| --- | --- | --- |
| `APP_PORT` | Web 服务对外端口 | `8080` |
| `DB_NAME` / `DB_USER` / `DB_PASSWORD` | PostgreSQL 数据库连接配置 | `consult_ai` |
| `ADMIN_USERNAME` / `ADMIN_PASSWORD` | 首次启动自动创建的初始管理员账号 | `admin` / `change-me-admin-password` |
| `APP_SECRET_KEY` | 模型 API Key / Git 凭据加密密钥（必填） | - |
| `JWT_SECRET` / `JWT_TTL` | JWT 签名密钥与有效期（必填） | - / `24h` |
| `HOST_PROJECTS_ROOT` | 宿主机只读工程根目录（留空则禁用目录接入） | 空 |
| `BASE_IMAGE_PREFIX` | 可选基础镜像加速前缀（需以 `/` 结尾） | 空 |
| `MAVEN_MIRROR_URL` | 可选构建阶段 Maven 镜像仓库地址 | 空 |

### 2. 构建并启动

```bash
docker compose up -d --build
```

启动完成后访问 `http://localhost:8080`，使用 `.env` 中配置的初始管理员账号登录并在「管理后台 -> 模型配置」中添加至少一个可用 LLM。

> [!IMPORTANT]
> - 请务必备份 `.env` 文件，尤其是 `APP_SECRET_KEY`。
> - 若前端使用 Nginx 等反向代理接入 SSE 问答接口，请确保开启 `proxy_buffering off;` 并设置足够的 `proxy_read_timeout`（后端已自动下发 `X-Accel-Buffering: no` 与 15s 心跳）。

## 本地开发与测试

### 后端测试

```bash
cd backend
mvn test
```

### 前端开发与测试

```bash
cd frontend
npm install
npm test -- --run
npm run build
```
