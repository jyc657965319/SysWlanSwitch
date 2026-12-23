# SysWlanSwitch

让 HyperOS / MIUI 系统应用也能在「应用信息 → 联网方式」里显示并操作 **WLAN 联网开关** 的 Xposed 模块（适配 LSPosed / Vector）。

## 功能

- 普通应用原本就有「WLAN / 数据-卡1 / 数据-卡2」三项；系统应用默认被手机管家隐藏 WLAN，只能设置移动数据。
- 本模块让**独占 UID 的系统应用**（如相册 `com.miui.gallery`、音乐 `com.miui.player`、视频 `com.miui.video`、浏览器 `com.android.browser`、小米画报 `com.miui.personalassistant` 等）在「应用信息 → 联网方式」中显示 `WLAN` 选项，并在摘要里显示。

## 安全说明（重要）

- 仅对 **`FLAG_SYSTEM` 且独占 UID**（`PackageManager.getPackagesForUid(uid).length <= 1`）的系统应用生效。
- 与 `android.uid.system` 等共享 UID 的核心系统应用（设置、SystemUI、手机管家自身等）**保持原样**，不显示 WLAN 开关。
  - 原因：MIUI 底层 `FirewallService.setWifiRule()` 对系统应用会遍历同 UID 的全部包写入规则；对共享 UID 1000 放开开关会连带 49 个系统包（含 SystemUI、Settings、网络组件）一起断 WLAN，严重影响系统稳定性。
- 普通应用不受影响；白名单应用保持原样。

## 原理

手机管家 `com.miui.securitycenter` 的 `com.miui.appmanager.ApplicationsDetailsActivity` 中：

- `Z2()` 生成「联网方式」摘要；系统应用分支不拼接 WLAN。
- `V3()` 通过 `miuix.appcompat.app.AlertDialog$Builder.setMultiChoiceItems(...)` 构造多选弹窗；系统应用分支只给数据卡1/数据卡2。
- `x3()` 是极小方法（只判断 `com.qti.qcc`），会被 ART 内联，hook 它无效（已实测）。

本模块改为 hook 调用点：

1. `miuix.appcompat.app.AlertDialog$Builder.setMultiChoiceItems(CharSequence[], boolean[], OnMultiChoiceClickListener)`：在系统应用弹窗顶部插入 `WLAN` 项，并把点击事件映射到原 listener（原系统应用分支 index 0→卡1、1→卡2；包装后把 `index - 1` 传回原 listener；index 0 时更新 `G0` 字段）。
2. `ApplicationsDetailsActivity.Z2()` 返回后：若为独占 UID 系统应用且 WLAN 允许（字段 `B0`），在摘要前拼接 `WLAN、`；若双卡数据全禁且 WLAN 允许则只显示 `WLAN`。

## 适用环境

- 机型/系统：小米 10 Pro（cmi），HyperOS `V816.0.9.0.TJACNXM`，Android 13
- 框架：Vector 2.2（LSPosed 分支）或 LSPosed / LSPosed_mod，Zygisk Next
- 作用域：`com.miui.securitycenter`
- 类名依赖手机管家版本；其他机型/版本未测试，可能需要调整字段/方法名。

## 安装

1. 在 Vector / LSPosed 中安装 `SysWlanSwitch.apk`，启用模块。
2. 作用域勾选「手机管家」（`com.miui.securitycenter`）。
3. 重启手机，或强制停止手机管家后重新打开「应用信息」页（模块已启用且作用域正确时，强停手机管家即可重新加载新代码）。
4. 打开任意独占 UID 系统应用的「应用信息 → 联网方式」，应看到 `WLAN` 选项；取消勾选并确定后，规则会写入 `com.miui.networkassistant.provider/wifi_firewall/<pkg>`。

## 文件

- `Hook.java`：模块核心代码（`com.doubao.syswlanswitch.Hook`）
- `AndroidManifest.xml`：模块清单（包名 `com.doubao.syswlanswitch`，label「系统WLAN开关」）
- `xposed_init`：Xposed 入口声明
- `strings.xml` / `arrays.xml`：模块资源与作用域声明
- `SysWlanSwitch.apk`：预编译安装包（使用自签名证书；仓库不包含签名私钥）

## 免责声明

仅供个人设备学习与研究使用。修改系统联网防火墙规则存在风险，请自行评估并保留可回滚方案（刷机包 / 卸载模块即可恢复原状）。