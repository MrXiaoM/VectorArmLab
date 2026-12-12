# VectorArmLab

基于 [`VectorDisplays`](https://github.com/MrXiaoM/VectorDisplays) 的第一人称手臂演示插件。单臂可挥手，双手道具可瞄准、换弹和抬臂格挡；这些都是视觉效果，不会发射弹射物或提供减伤。客户端只需资源包，无需模组，无需着色器。

GPT-6.2-Sol 主要参与此示例插件的开发。

<img width="856" height="512" alt="步枪演示" src="https://github.com/user-attachments/assets/c7a1c3aa-799d-400a-92e3-8955d79a78cd" />

## 构建与安装

1. 使用 JDK 25 执行 `./gradlew build`（Windows 用 `gradlew.bat build`）。发布产物统一在 `out/`：插件 JAR 从原来的 `build/libs/` 复制过去，资源包直接打为 `out/VectorArmLab-resource-pack.zip`。
2. 服务器安装本插件、`VectorDisplays` 1.2.0 和 `PacketEvents` 2.13.0+；`SkinsRestorer` 可选。
3. 将 `out/VectorArmLab-resource-pack.zip` 放到客户端的 `resourcepacks/` 并启用，或通过服务端分发。资源包支持 Java 版 **1.21.4–26.4**。
4. 请**务必使用构建打包的资源包 zip**，而不是使用 `resource-pack` 目录的原始资源包。

## 试玩

- **双手演示**：主手拿着演示道具、副手为空时自动展示。
  - 执行命令 `/varm give rifle` 获得演示道具
  - `鼠标右键` 瞄准
  - `鼠标左键` 射击（演示只有播放上跳效果和音效）
  - `F` 换弹
  - `Shift` 抬臂格挡
  - 快捷栏切换物品收起枪械
- **单臂演示**：主手拿着隐手纸张并清空副手，再执行 `/varm show`。
  - 执行命令 `/varm give arm` 获得演示道具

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

但是，`colors` 不支持 Alpha 通道，意味着双层皮肤处理起来会很复杂，所以我们的双层皮肤实现没有支持半透明，否则会产生较大的模型资源占用，详见下文。

剩下的就是对展示实体进行变换来做动画的事情了，比较麻烦的就只有这两个手臂的实现。

### 双层皮肤

外层模型在底层的每一侧向外扩 `0.25` 个模型单位，袖口就有了凸出的轮廓。外层的每个像素都有正反两个面，从袖口往里看也能看到外层的内侧。

资源包只存一半外层的模型：两个相邻的长面，加上手臂两端的各半个面，互相中心对称。每只手臂用两个 `ItemDisplay` 实体，拼出完整的外层：

- 第一个用 `DisplayType.NONE` 模式，画整只手臂的完整底层，同时画半边外层。
- 第二个用 `DisplayType.FIXED` 模式，画这只手臂的另一半外层。按模型的 `display.fixed` 把同一半外层绕手臂中心转 `180°`，来画另一半的皮肤。
- 两个实体收到相同的位移、旋转、缩放和插值时长，所以做动作时会一起动。

绘制外层时，两个实体用同一个 `item_model`，各自通过 `custom_model_data` 传颜色和开关：

- `colors` 先放各自负责的外层像素的 RGB；第一个实体再接上整只手臂的底层 RGB。
- `flags[0]` 控制是否画手臂底层，`flags[1]` 为真时启用双层模型。
- 从 `flags[2]` 开始，每个开关对应一个外层像素，由插件控制：原皮肤的 Alpha 为 `0–127` 时留空，为 `128–255` 时按不透明绘制。
- 从 `flags[2]` 开始实际控制的每一个像素，实际上都是一个模型，目前提供了总共 `~200` 个模型用于像素点。
- 如果要提供半透明像素支持，还需要增加更多模型用于提供半透明像素点，所以目前没有支持半透明。
  - 只提供 `50%` 透明度的情况下需要 `~800` 个模型，更精细的情况则需要 `~5000` 个模型，均衡显示效果和性能来看，支持半透明显然不划算。
  - 这一切都是 `colors` 的颜色值不支持 Alpha 通道导致的，如果支持 Alpha 通道，甚至不需要这 `~200` 个模型用于像素点。

第二个实体负责的区域没有可见像素时，就给它一个空物品。换肤只替换两个实体展示的物品，动画沿用当前姿势。实际除非玩家皮肤根本没有画袖子这一层，很难出现空物品的情况。

## 源码与素材

- 插件入口：[`VectorArmLab`](src/main/java/top/mrxiaom/hologram/vector/armlab/VectorArmLab.java)；命令与配置：[`ArmCommands`](src/main/java/top/mrxiaom/hologram/vector/armlab/command/ArmCommands.java)、[`LabConfig`](src/main/java/top/mrxiaom/hologram/vector/armlab/config/LabConfig.java)。
- 会话、道具与调度：[`ArmSessions`](src/main/java/top/mrxiaom/hologram/vector/armlab/session/ArmSessions.java)、[`ArmBlocker`](src/main/java/top/mrxiaom/hologram/vector/armlab/item/ArmBlocker.java)、[`PlayerTasks`](src/main/java/top/mrxiaom/hologram/vector/armlab/scheduler/PlayerTasks.java)。
- 皮肤预取与采色：[`LoginSkins`](src/main/java/top/mrxiaom/hologram/vector/armlab/skin/LoginSkins.java)、[`ArmSkinService`](src/main/java/top/mrxiaom/hologram/vector/armlab/skin/ArmSkinService.java)、[`ArmSkinsRestorer`](src/main/java/top/mrxiaom/hologram/vector/armlab/skin/ArmSkinsRestorer.java)、[`ArmPixels`](src/main/java/top/mrxiaom/hologram/vector/armlab/skin/ArmPixels.java)。
- 展示与动画：[`ArmDisplay`](src/main/java/top/mrxiaom/hologram/vector/armlab/display/ArmDisplay.java)、[`RifleZoom`](src/main/java/top/mrxiaom/hologram/vector/armlab/display/RifleZoom.java)、[`ArmPose`](src/main/java/top/mrxiaom/hologram/vector/armlab/animation/ArmPose.java)、[`RiflePose`](src/main/java/top/mrxiaom/hologram/vector/armlab/animation/RiflePose.java)、[`RifleMotion`](src/main/java/top/mrxiaom/hologram/vector/armlab/animation/RifleMotion.java)。

道具的 [Blockbench 工程](blockbench/m1-carbine.bbmodel) 可编辑；导出后手动更新[资源包素材](resource-pack/assets/vectordisplays/)，保留原有模型 ID 和挂点。

Gradle 的 `generateArmSleeves` 任务根据 `resource-pack/assets/vectordisplays/models/item/` 中的经典臂和纤细臂底模，生成双面袖层、旋转父模型及 `items/arm_classic.json` 和 `items/arm_slim.json`。生成文件保存在 `build/generated/arm-sleeves/`，不写回源码。修改素材后直接构建即可；只需打包资源包时可执行 `./gradlew resourcePackZip`。

插件源码与原创素材按 [LICENSE](LICENSE) 发布；Minecraft、Steve 与原版素材归其权利人所有。
