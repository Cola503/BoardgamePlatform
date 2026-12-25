# BoardgamePlatform 代码上传与 Git 版本保留方案

在 `D:\Project\BoardgamePlatform` 把当前阿瓦隆与 UNO 的源码保存为第一个 Git 提交，推送到自己有写权限的私有仓库，再给这次提交加上标签 `baseline-dual-game`。以后每次提交保留一次可查的变更，每个正式发布版本有独立标签。换电脑时，凭仓库地址和标签即可取回对应源码。

项目盘点时，本机已安装 Git for Windows，项目根目录尚未初始化 Git。首次入库按第 1–3 节执行，日常修改从第 4 节开始，查看和找回旧版见第 5 节。以下命令使用 PowerShell，每段完成后先核对结果，遇到报错先处理该行。示例以 `main` 为主分支，接入已有仓库时沿用其实际默认分支。

## 1. 确定首次提交的文件

| 文件或目录 | 本项目的处理方式 |
| --- | --- |
| `pom.xml`、`.mvn/`、四个 Maven 模块、`verification/` | 提交构建配置、Java 源码、单元及联机测试、网页与运行所需的图片和音频 |
| `README.md`、`docs/`、`Start.cmd`、`Play-LAN.cmd`、`deploy/` | 提交说明、接口文档、验收记录、启动和部署脚本。此项目的 README、部署文档与脚本含实际服务器地址，适合先放在私有仓库 |
| `dist/` | 保留 `conf/`、`Start-All.ps1`、`Stop-All.ps1` 和 `README.md`。这里同时有 JAR、第三方 Nginx、运行日志及约 40 MB 的分发包，分开处理 |
| `output/`、`print/` | 保留作为需求依据的设计 PDF，以及印刷制版脚本和输入素材。导出的印刷成品、校验 PDF 和交接 ZIP 可单独归档 |
| `data/`、`*.sqlite*`、`.cache/`、各模块的 `target/`、本机凭据 | 排除出源码仓库。SQLite 含玩家身份、手牌等对局状态，使用独立数据库备份。需要留存的已发布 JAR 和 SHA-256 可放在私有发布附件或制品库 |

根目录已有的 `.gitignore` 已覆盖 `target/`、`data/`、`.cache/`、IDE 配置、日志、SQLite、`*.pem` 和 `.env`。首次执行 `git add` 前，用编辑器保留原内容，把以下规则追加一次并保存。

```gitignore
# 本机凭据和缓存
.env.*
!.env.example
*.key
*.ppk
*.p12
*.pfx
*.jks
*.keystore
id_rsa
id_ed25519
node_modules/
__pycache__/
*.pyc

# 分发包和印刷输出
/dist/app/
/dist/nginx/
/dist/logs/
/dist/*.zip
/dist/*.tar.gz
/output/*.zip
/print/**/成品/
/print/**/*.zip
/print/**/制版素材/填字打印校验.pdf
```

`.env.example` 仅用于存放示例值。脚本和文档中的明文也会随提交上传，暂存时一并核对其中的部署地址、配置与凭据。忽略规则只作用于未跟踪的文件。若真实凭据已推送，应先在对应服务撤销或轮换凭据，再处理仓库中已有的记录。

## 2. 在本机保存第一个版本

```powershell
Set-Location -LiteralPath 'D:\Project\BoardgamePlatform'
git init -b main
git config --local user.name (Read-Host '输入提交记录中的署名')
git config --local user.email (Read-Host '输入提交记录中的邮箱')
git rev-parse --show-toplevel
```

最后一行应显示当前项目根目录。上述署名只用于这个仓库。先检查忽略规则，再按路径暂存。这里的 `--` 用来分隔 Git 选项和文件路径。

```powershell
git check-ignore -v -- data/platform.sqlite .cache/m2/probe platform-server/target/boardgame-platform.jar dist/app/boardgame-platform.jar .env.local
git add -- .gitignore .mvn pom.xml README.md Start.cmd Play-LAN.cmd platform-core game-avalon game-uno platform-server verification deploy docs
git add -- dist/conf dist/Start-All.ps1 dist/Stop-All.ps1 dist/README.md 'output/pdf/圆桌游馆-多桌游网站设计与UNO规则.pdf' 'print/噜噜桌游卡/制版素材'
git -c core.quotepath=false diff --cached --name-only
git diff --cached --stat
git status --short
```

第一条命令应为五个示例路径各显示一条匹配规则。检查暂存清单中有四个模块的 `pom.xml`、`src/` 下的源码和测试、静态资源与接口文档。如果首次暂存误选文件，可用 `git rm --cached -- '误选文件的实际路径'` 撤回该文件的暂存，本地文件仍在。下列命令分别构建当前代码和保存源码基线。

```powershell
mvn -B -ntp verify
if ($LASTEXITCODE -ne 0) { throw '构建未通过，请查看 Maven 输出' }
git commit -m '建立阿瓦隆与 UNO 双游戏源码基线'
git log -1 --oneline
```

记下提交 ID。Git 历史从这个快照开始。若还需保留此前仅含阿瓦隆的源码版本，应使用当时的源码快照。现有旧 JAR 可以作为对应的二进制档案保存。

## 3. 连接远程并上传

在 GitHub、Gitee 或公司 GitLab 上创建私有仓库 `BoardgamePlatform`。新建时跳过平台自动生成的 README、许可证和 .gitignore，直接复制仓库的 HTTPS 克隆地址。若已配好 SSH，也可使用其 SSH 克隆地址。HTTPS 登录按托管平台的凭据提示完成，克隆地址只填写仓库路径。

```powershell
$repoUrl = Read-Host '粘贴私有仓库克隆地址'
git remote add origin $repoUrl
git remote get-url origin
$remoteRefs = @(git ls-remote origin)
if ($LASTEXITCODE -ne 0) { throw '无法读取远程仓库，请核对地址和登录权限' }
$remoteRefs
```

`origin` 是这个远程仓库在本机的简称。若已存在，先用 `git remote get-url origin` 核对，确认需要改地址时才执行 `git remote set-url origin $repoUrl`。连接成功且最后一行无输出，表示远程没有可见引用，可以执行下面的首次推送。若列出了远程分支，走文末的「远程已有提交」步骤。若只有标签且需要接续其历史，先在托管平台从目标标签创建默认分支，再按附录导入。

```powershell
git push -u origin main
```

推送成功后，在托管页面确认默认分支为 `main`，并能打开 `game-uno/pom.xml` 和 `docs/接口功能.md`。如果能读取仓库但推送返回 403 或 `Permission denied`，核对当前认证账号的写入权限。接着在已同步的主分支保存基线标签。

```powershell
git tag -a baseline-dual-game -m '阿瓦隆与 UNO 双游戏首次入库'
git push origin refs/tags/baseline-dual-game
git rev-parse HEAD
git rev-list -n 1 baseline-dual-game
git ls-remote origin refs/heads/main 'refs/tags/baseline-dual-game^{}'
```

**首次上传的验收标准**是本机 HEAD、本机标签指向的提交、远程主分支和远程标签指向的提交四者相同。`^{}` 取出附注标签实际指向的提交。普通的分支推送之后要单独推送标签。遇到推送中断，用最后三条命令核对，只补推缺少的分支或标签。

## 4. 日常修改与正式版本

一个独立改动使用一个短期分支，源码、对应测试和接口变更放在同一组提交中。下面以修改房间断线恢复为例。先从最新主分支开始。

```powershell
git switch main
git pull --ff-only
git switch -c fix/room-reconnect
```

完成修改后，按实际改动替换文件路径和提交说明。运行测试，查看将要提交的差异，再推送工作分支。

```powershell
mvn -B -ntp verify
if ($LASTEXITCODE -ne 0) { throw '请先处理测试失败' }
git add -- platform-server/src/main/java/io/boardgame/server/LiveRoom.java platform-server/src/test/java/io/boardgame/server/UnoRoomServiceTest.java
git diff --cached
git commit -m '修复房间断线后的恢复逻辑'
git push -u origin fix/room-reconnect
```

在托管页面创建 Pull Request 或 Merge Request，把该分支合并到主分支。随后在本机执行 `git switch main` 和 `git pull --ff-only`。已关联远程的工作分支若遇到 `non-fast-forward`，先执行 `git fetch origin`，再用 `git log --oneline --left-right 'HEAD...@{upstream}'` 查看双方新增提交。双方有共同历史时，可在干净的工作区执行 `git merge '@{upstream}'`，解决冲突、复测后再推送。

**正式发布时**可依次使用 `v0.1.0`、`v0.1.1` 等附注标签，每个已发布标签固定指向对应提交。当前 Maven 版本为 `0.1.0-SNAPSHOT`，`/health` 的 `1.4.1` 是兼容协议标识。计划发布 `v0.1.0` 时，先在版本提交中对齐父工程版本和各子模块的父版本，再在已合并且测试通过的提交上执行以下命令。

```powershell
git tag -a v0.1.0 -m '发布 0.1.0'
git push origin refs/tags/v0.1.0
git show --no-patch v0.1.0
```

发布记录中保存 Git 标签、提交 ID、测试结果以及实际发布的 JAR 摘要。JAR 摘要可用 `Get-FileHash -Algorithm SHA256 -LiteralPath 'platform-server/target/boardgame-platform.jar'` 取得。完整回归命令与服务发版流程分别见项目的 [README](../README.md) 和[版本发布手册](阿瓦隆腾讯云迁移与版本发布手册.md)。

## 5. 从远程取回旧版，或撤销已合并的改动

在日常开发目录执行下列命令，取回远程标签，列出本机可用的版本，查看最近的提交，再比较当前提交和基线的文件差异。

```powershell
git fetch origin --tags
git tag --list
git log --oneline --decorate -12
git diff --stat baseline-dual-game HEAD
```

**换电脑或验证基线**时，把指定标签克隆到一个新的目录。目标路径选在项目目录之外，例如 `D:\Project\BoardgamePlatform-baseline`。

```powershell
$repoUrl = Read-Host '粘贴同一仓库的克隆地址'
$restoreDir = Read-Host '输入新副本的完整路径'
git clone --branch baseline-dual-game $repoUrl $restoreDir
if ($LASTEXITCODE -ne 0) { throw '克隆失败，请核对目标目录和权限' }
Set-Location -LiteralPath $restoreDir
git rev-parse HEAD
mvn -B -ntp verify
```

核对提交 ID 与第 3 节一致，且构建显示 `BUILD SUCCESS`。检出标签时 Git 提示 `detached HEAD` 属于正常行为，需要在此版本上修复时执行 `git switch -c fix/from-baseline`。新环境需准备 JDK 21、Maven 及项目依赖。

**撤销主分支上的一次普通提交**时，在日常开发用的克隆目录执行下列命令。`revert` 会新增一个反向提交，原提交和后续提交仍在历史中。

```powershell
git switch main
git pull --ff-only
git switch -c fix/revert-change
git log --oneline -15
$badCommit = Read-Host '输入要撤销的普通提交 ID'
git revert --no-edit $badCommit
```

出现冲突时先用 `git status` 找到文件，解决并暂存后执行 `git revert --continue`。验证通过后执行 `git push -u origin fix/revert-change` 并合并。运行中的服务与 SQLite 存档需要按发布手册另行处理，尤其要核对旧包能否读取现有的双游戏快照。

**需要额外的离线副本时**，可在日常仓库中将本地所有分支、标签及其可达历史打成一个 Git bundle。先提交需要保留的修改，再执行下列命令，在提示处填写项目目录之外、已存在的备份目录。

```powershell
git fetch origin --tags
$backupDir = Read-Host '输入已有备份目录的完整路径'
$bundlePath = Join-Path $backupDir ("BoardgamePlatform-{0}.bundle" -f (Get-Date -Format 'yyyyMMdd-HHmmss'))
git bundle create $bundlePath --all
if ($LASTEXITCODE -ne 0) { throw '版本归档创建失败' }
git bundle verify $bundlePath
```

将校验通过的文件保存到独立存储。恢复时可在上面的克隆命令中用 bundle 文件的完整路径替换仓库地址。

## 附录　远程已有提交

即使远程只有平台生成的 README，也应保留其历史。若第 2 节刚建立了一个本地初始提交，可从原项目目录执行下列命令，把这一个提交导入远程历史上的新分支。选择一个新的同级目录，操作完成后在新克隆中继续维护。

```powershell
$sourceRepo = (Get-Location).Path
$repoUrl = git remote get-url origin
$importDir = Join-Path (Split-Path -Parent $sourceRepo) 'BoardgamePlatform-import'
git clone $repoUrl $importDir
if ($LASTEXITCODE -ne 0) { throw '克隆失败，请核对地址与目标目录' }
Set-Location -LiteralPath $importDir
git config --local user.name (git -C $sourceRepo config user.name)
git config --local user.email (git -C $sourceRepo config user.email)
git switch -c import/dual-game
git fetch --no-tags $sourceRepo main
git cherry-pick FETCH_HEAD
```

若 README 或忽略规则冲突，运行 `git status`，在编辑器中合并需要保留的内容，用 `git add -- 文件路径` 标记解决，再执行 `git cherry-pick --continue`。要取消此次导入可执行 `git cherry-pick --abort`。

导入成功后执行 `git push -u origin import/dual-game`，在托管页面合并到原默认分支。回到该默认分支并执行 `git pull --ff-only`，然后按第 3 节在合并后的提交上打基线标签并核验。若标签名已被使用，核对它所指的提交，为新的基线选择新名称。

**本项目的演练结果**　使用两个临时本地远程仓库，分别验证了空仓首次上传和已有 README 的冲突合并。13 个模拟的存档、缓存、分发包等路径均被忽略。按基线标签重新克隆后，使用本机已有的 Maven 依赖缓存构建，130 项 Java 测试全部通过。另已验证反向提交能恢复原文件内容，离线 bundle 能按标签恢复源码。
