# 04 原生采样交接

基线为 `3060311`。所有任务控制、进度和读取方法都在服务端游戏线程调用。

| 调用方 | 入口和约定 |
| --- | --- |
| 03 / 09 工作台 | 每个作者屏幕持有一个 `client.EditorSurfaceReference`。在地表实景模式、当前维度和已确认授权下调用 `draw(GuiGraphics, MapViewport)`，然后叠加区域、选框。调用实例方法 `boolean visibleAt(double worldX, double worldZ)` 查询镜头或光标处当前是否显示原生像素，亦支持整数重载。首屏粗采样时表示该处已有可见参考。离屏或撤权调用 `close()`。09 将调用从 `AtlasScreen.renderJourneyUnderlay` 的 day 开关中提出来；JourneyMap 有片时仍可选叠加。 |
| 05 开始任务 | `RegionPreparation.start(ServerPlayer,String)` 准备区域，默认仅取已加载区块或磁盘上的 FULL 区块。显式扩展用三参重载。临时矩形用 `UUID rectangle(ServerPlayer,int minX,int minZ,int maxX,int maxZ,boolean expand)`，上界排除。未接受返回 null。操作 ID、草稿版本、持久化、玩家可见范围与发布回执由 05 管理。 |
| 03 / 05 任务面板 | `progress(p)` 返回任务 UUID、区域、完成/总数、缺失/失败数和状态；`outline(p,task)` 取范围副本。`prioritize(p,task,x,z)` 优先处理新镜头附近的剩余瓦片。取消用 `cancel(p)`，同一次在线会话内用 `resume(p,task)` 续作或重试缺失/失败项。完成或放弃后用 `discard(p,task)` 释放会话。每个服务器一次服务一位作者，断线、换维度、撤权、区域改形使任务失效。 |
| 05 草稿交付 | `ready(p,task)` 枚举尚未签收的 ChunkPos，`tile(p,task,pos)` 返回 gzip NBT 字节副本。05 落盘成功后调用 `acknowledge(p,task,pos)` 释放对应缓存。压缩草稿上限 32 MiB，积压满时暂停，签收后可续作。取出 `terrain` 交给旧 TerrainSurvey.load，按同一区域合并后走显式发布。 |
| 06 / 08 几何 | `NativeSurfaceTile.load(CompoundTag).at(worldX,worldZ)` 取不可变 Column，null 表示未知。顶/地分别提供高度、方块注册名，另有地图色、保底类型、树冠、水体、建筑标记。groundY 为 Integer.MIN_VALUE 时当前带宽内未找到地面。局部切片可调用 `NativeSurfaceTile.read(ChunkAccess,int worldX,int worldZ,int minY,int maxY)`，上下限包含，传入对应的已取得区块。 |

`src/test/resources/survey/surface-fixture.nbt.gz` 是隔离 GameTest 的真实世界生成夹具，包含水面、石质水床、树冠和树下地面。格式版本 1，瓦片为 16×16 方块，行优先、北在上，列索引为 `(z & 15) * 16 + (x & 15)`。无须变更旧调查 NBT 或网络消息号。

## 复测

使用专用克隆和 Java 17。运行 `gradlew -I tools/survey-game.gradle runGameTestServer` 检查真实屋顶、缺失区块、部分交付、暂停续作和双表面。运行 `gradlew -I tools/survey-game.gradle runClient` 在隔离的 run 目录创建创造世界，打开已授权工作台并临时打开现有参考开关，在两个倍率截图。测试代码和结构模板仅随该初始化脚本载入。生产构建使用 `gradlew build verifyTerrain`。

只读复制实际存档用 `python tools/survey-copy-examples.py <content.json> <世界/region> build/qa/chapter --full-region <区域ID>`。再给 GameTest 传入 `-PsurveySamples=build/qa/chapter`，输出在该目录的 pixels 下。其他区域抽查标签、首顶点和中间顶点所在区块。私有几何、地图和区块副本都留在本地 build 目录。

本机离线复测用缓存的 Gradle 8.8，跳过已有的客户端素材下载。初始化脚本可通过 `-PsurveySrgUtils=<含 srgutils-0.4.15.jar 的目录>` 为测试运行补齐工具依赖。普通构建不使用该替代。
