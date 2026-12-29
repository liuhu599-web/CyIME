# APK 交付证据记录（离线输入法 fork）

每版交付时成套记录，缺项写「未做」，不写通过。源码仓库不含正式 APK 与签名钥匙，
大小/哈希/证书/testOnly 结论只能来自对具体产物的亲验，不能从源码推断。

| 项 | 记录 |
|---|---|
| 构建提交 | （git rev-parse HEAD 全号） |
| 分支 | screen-reader-mode |
| 构建命令 | （实际命令；禁止任何 android.injected.* 属性） |
| 文件名 | OfflineIME-<版本>[-debug]-arm64-v8a.apk |
| ABI | arm64-v8a（splits/abiFilters 已锁定，无 universal） |
| 大小（字节） | |
| SHA-256 | |
| 包名 | com.cyletix.cyime.sr |
| versionName / versionCode / SR_EDITION | |
| 签名证书 SHA-256 指纹 | （须与上一版一致才可覆盖升级） |
| manifest testOnly | 必须无（有则普通安装报 -15，作废重打） |
| zip 完整 / dex / 内置清单核对 | |
| CI 记录 | （workflow 名、run 号、结论；云端包无正式签名，不能直接覆盖装） |
| 真机待验 | |

注意：`cyime-release.jks` 是另一把新生成的密钥，与正式签名钥匙不是同一把，
用它签的包不能证明可覆盖升级，也不能当正式交付包。钥匙与口令不进仓库。
