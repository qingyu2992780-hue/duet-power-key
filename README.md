# Duet 电源键

在 vivo / iQOO 手机上，长按电源键直接唤出 **Claude Duet** 的语音小窗，代替小V。

> Long-press the power button on vivo / iQOO phones to open the Claude Duet voice sheet instead of vivo's built-in assistant. No root, no permissions beyond an accessibility service. The README and code comments are in Chinese.

这是个人做的小工具，和 Anthropic、vivo 都没有关系。

## 效果

- 长按电源键，一张和 Duet 小窗一样的卡片从底部缓缓升起，屏幕边缘亮起一圈炫彩光，然后换成真的 Duet 小窗，直接说话。
- 全程留在当前应用，不跳转。
- 关闭时小窗整张滑下去，光同时淡掉。
- 收起小窗可以接着聊，光会一直亮着。

不需要 root，不刷机，不解锁，也不删除小V。

## 适用范围

只在一台手机上完整测试过：**iQOO Z10 Turbo+，OriginOS 6（安卓 16），竖屏**。其他 vivo / iQOO 机型也许能用，没有验证。别的品牌用不了，因为它靠的是小V被长按唤起这件事。

最低安卓 13。

## 安装

1. 按下面的方法编译，得到 `out\duet-key.apk`，装到手机上。
2. 装好 Claude Duet 并登录。
3. 在系统设置里逐项打开（各版本叫法可能略有不同）：
   - 默认数字助理应用：选 **Claude Duet**。
   - 小V设置里的 **长按电源键唤醒**：保持开启。关掉它，长按就不会触发了。
   - 无障碍：打开 **Duet 电源键**。
   - Duet 电源键的权限：允许 **后台弹出界面**。
   - Claude Duet 的权限：允许 **后台弹出界面** 和 **悬浮窗**。
4. 长按电源键试试。

可选的调整：

- 小V设置 → 便捷对话 → **键盘输入**：打开后，小V不再在电源键旁边放它自己的半圆光效。
- 弹出时屏幕四周闪一下黑框，是安卓的隐私提示，表示助手可以读取屏幕。在默认助理的设置页关掉“使用屏幕上的文字内容”和“使用屏幕截图”，它就不闪了，代价是不能把当前屏幕发给 Duet。
- 屏幕边上如果多出一个带机器人图标的悬浮按钮，那是系统的无障碍快捷方式。在无障碍里关掉“Duet 电源键”的快捷方式即可，主开关要留着。

## 编译

需要 Windows、JDK 17 以上、Android SDK（build-tools 和 android-36 平台）。没有用 Gradle。

```powershell
.\build.ps1
```

默认读取 `ANDROID_HOME` 和 `JAVA_HOME`，也可以用 `-BuildTools`、`-AndroidJar`、`-Jdk` 指定路径。

第一次编译会生成你自己的签名密钥 `signing.jks`。请留好它，换了密钥就不能直接覆盖安装；也不要把它传到网上。

## 原理

系统不让普通应用接管电源键，所以这里借小V来触发：

1. 按住约 0.5 秒，系统弹出小V。无障碍服务收到小V面板的窗口通知。
2. 立刻用卡片盖住小V，亮起边缘光，启动一个透明的中转页，再关掉小V。
3. 中转页拿到焦点后，通过 `SearchManager.launchAssist` 请系统唤出默认助手，也就是 Duet 的小窗。
4. Duet 弹好后卡片淡掉，露出真的小窗。关闭时反过来，卡片先接住小窗再滑下去。

`launchAssist` 不是公开接口，靠反射调用，系统升级后可能失效。失效时会改为点击 Duet 的“语音对话”小组件（要先在应用里点一次“开启直接语音”），再不行就打开 Duet 应用。

| 文件 | 作用 |
|---|---|
| `PowerMenuService` | 无障碍服务：发现小V、关掉它、判断通话何时结束 |
| `TriggerActivity` | 透明中转页：唤出 Duet，并垫在小窗下面 |
| `Cover` | 屏幕边缘的炫彩光（AGSL） |
| `SheetStub`、`SheetFace` | 升起和滑下的卡片：动画和画面 |
| `VoiceWidget` | 备用方案：Duet 的语音小组件 |

## 隐私

- 清单里没有申请任何权限：不联网，不录音，不读存储。
- 无障碍服务只接收小V的窗口通知，并声明了不读取屏幕内容。
- 它能知道“有应用在用语音方式收音”，用来决定光什么时候灭；不知道是谁，也听不到内容。

可以在 `AndroidManifest.xml` 和 `res/xml/power_menu_service.xml` 里核对。

## 已知问题

- 从桌面关闭小窗时，桌面图标会轻轻弹一下。
- 横屏时没有卡片，小V可能会闪一下。
- 在小窗里打字、键盘还开着时点 ×，关闭动画会乱一下。
- 锁屏时不起作用，长按出来的仍是小V。
- 语音唤醒小V时，也会变成 Duet。
- Duet 自己中断收音时，小窗可能会直接关掉，再长按一次就行。
- 卡片是照着 Duet 的浅色主题画的。Duet 改版或换成深色主题后会对不上，要改 `SheetFace` 和 `TriggerActivity.SHEET_COLOR`。
- 没有改动系统的关机菜单，测试时一直按住约 2.5 秒会出现，但最近的版本没有重新确认。

## 停用

在无障碍里关掉“Duet 电源键”，或者直接卸载，长按就会恢复成小V。

## 许可证

[MIT](LICENSE)：可以随意使用、修改和再发布，保留版权声明即可，不提供任何担保。

## 说明

Claude 和 Claude Duet 是 Anthropic 的产品，小V、OriginOS 是 vivo 的产品，名称归各自所有者。代码由 Claude 协助编写。
