# VectorArmLab

基于 [`VectorDisplays`](https://github.com/MrXiaoM/VectorDisplays) 的第一人称手臂演示插件。单臂可挥手，双手道具可瞄准、换弹和抬臂护面；这些都是视觉效果，不会发射弹射物或提供减伤。客户端只需资源包，无需模组，无需着色器。

GPT-6.2-Sol 主要参与此示例插件的开发。

<img width="856" height="512" alt="步枪演示" src="https://github.com/user-attachments/assets/c7a1c3aa-799d-400a-92e3-8955d79a78cd" />

## 构建与安装

1. 使用 JDK 25 执行 `./gradlew build`，构建后插件 JAR 位于 `build/libs/`。
2. 服务器安装本插件、`VectorDisplays` 1.2.0 和 `PacketEvents` 2.13.0+；`SkinsRestorer` 可选。
3. 将 [`resource-pack/`](resource-pack/) 整个目录复制到客户端的 `resourcepacks/` 并启用。资源包支持 Java 版 **1.21.4–26.4**。服务端分发时，请自行压缩或者使用 CraftEngine 等资源包管理插件。

## 试玩

- **双手演示**：主手拿着演示道具、副手为空时自动展示。
  - `鼠标右键` 瞄准
  - `鼠标左键` 射击（演示只有播放上跳效果和音效）
  - `F` 换弹
  - `Shift` 抬臂格挡
  - 快捷栏切换物品收起枪械
- **单臂演示**：主手拿着隐手纸张并清空副手，再执行 `/varm show`。

`/varm` 是 `/vectorarmlab` 的别名。

| 命令 | 用途 |
| --- | --- |
| `/varm help` | 查看可用命令。 |
| `/varm give <arm\|rifle>` | 手动领取隐手纸张或双手演示道具。 |
| `/varm show [main\|right\|left] [skin\|test-classic\|test-slim]` | 单臂演示，默认 `main skin`。 |
| `/varm rifle [skin\|test-classic\|test-slim]` | 为双手演示选用本人皮肤或诊断图案，非必需。 |
| `/varm aim <hold\|toggle>` | 选择按住或单击切换瞄准，默认按住。 |
| `/varm swing` | 播放一次挥动。 |
| `/varm hide` | 停止展示；双手道具换下再拿起后自动恢复。 |
| `/varm reload` | 重载配置，仅影响之后登录的玩家。 |

演示命令需要 `vectorarmlab.use` 权限，重载单独需要 `vectorarmlab.reload` 权限；两项权限默认授予 OP。持有道具时的自动演示不需要命令权限。

模型与动画仅支持第一人称查看，切换第三人称会看到展示实体的本体。

玩家进服时，自动下载、获取皮肤。在配置文件 `plugins/VectorArmLab/config.yml` 的 [`skin-source`](src/main/resources/config.yml) 可选择 `skinsrestorer` 或 `mojang`，未安装 SkinsRestorer 时默认使用 Mojang 源。获取完皮肤之前默认使用 Steve 皮肤。

## 实现

玩家手中的纸，是一个第一人称视角 `scale: [0, 0, 0]` 的物品，用于隐藏第一人称手臂。

插件会发包给玩家生成物品展示实体，使用 VectorDisplays 的 Terminal.mountTo 类似方法将其固定到玩家眼睛位置，跟随玩家视角转动而移动。

演示中的两个手臂都是物品展示实体，设置了
+ [`item_model`](https://zh.minecraft.wiki/w/%E6%95%B0%E6%8D%AE%E7%BB%84%E4%BB%B6?variant=zh-cn#item_model) 组件，指向 `vectordisplays:arm_classic` 或 `vectordisplays:arm_slim`
+ [`custom_model_data`](https://zh.minecraft.wiki/w/%E6%95%B0%E6%8D%AE%E7%BB%84%E4%BB%B6?variant=zh-cn#custom_model_data) 组件，将玩家皮肤纹理的手臂部分写入 `colors` 里面，供物品模型使用

能这么干是因为，[物品模型映射](https://zh.minecraft.wiki/w/%E7%89%A9%E5%93%81%E6%A8%A1%E5%9E%8B%E6%98%A0%E5%B0%84#model) 的 model 支持在着色索引中使用 `custom_model_data` 的 `colors` 作为着色颜色。所以构建一个纯白手臂模型，只要传很多个颜色进来，就能硬生生组合为纹理了。

剩下的就是对展示实体进行变换来做动画的事情了，比较麻烦的就只有这两个手臂的实现。

## 源码与素材

- 插件入口：[`VectorArmLab`](src/main/java/top/mrxiaom/hologram/vector/armlab/VectorArmLab.java)；命令与配置：[`ArmCommands`](src/main/java/top/mrxiaom/hologram/vector/armlab/command/ArmCommands.java)、[`LabConfig`](src/main/java/top/mrxiaom/hologram/vector/armlab/config/LabConfig.java)。
- 会话、道具与调度：[`ArmSessions`](src/main/java/top/mrxiaom/hologram/vector/armlab/session/ArmSessions.java)、[`ArmBlocker`](src/main/java/top/mrxiaom/hologram/vector/armlab/item/ArmBlocker.java)、[`PlayerTasks`](src/main/java/top/mrxiaom/hologram/vector/armlab/scheduler/PlayerTasks.java)。
- 皮肤预取与采色：[`LoginSkins`](src/main/java/top/mrxiaom/hologram/vector/armlab/skin/LoginSkins.java)、[`ArmSkinService`](src/main/java/top/mrxiaom/hologram/vector/armlab/skin/ArmSkinService.java)、[`ArmSkinsRestorer`](src/main/java/top/mrxiaom/hologram/vector/armlab/skin/ArmSkinsRestorer.java)、[`ArmPixels`](src/main/java/top/mrxiaom/hologram/vector/armlab/skin/ArmPixels.java)。
- 展示与动画：[`ArmDisplay`](src/main/java/top/mrxiaom/hologram/vector/armlab/display/ArmDisplay.java)、[`RifleZoom`](src/main/java/top/mrxiaom/hologram/vector/armlab/display/RifleZoom.java)、[`ArmPose`](src/main/java/top/mrxiaom/hologram/vector/armlab/animation/ArmPose.java)、[`RiflePose`](src/main/java/top/mrxiaom/hologram/vector/armlab/animation/RiflePose.java)、[`RifleMotion`](src/main/java/top/mrxiaom/hologram/vector/armlab/animation/RifleMotion.java)。

道具的 [Blockbench 工程](blockbench/m1-carbine.bbmodel) 可编辑；导出后手动更新[资源包素材](resource-pack/assets/vectordisplays/)，保留原有模型 ID 和挂点。

插件源码与原创素材按 [LICENSE](LICENSE) 发布；Minecraft、Steve 与原版素材归其权利人所有。
