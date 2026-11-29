# 05 发布验证 · 2026-11-29

基线 `3060311`，实现 `19c1c6d`。测试使用分支副本、Forge 47.4.8 和协议 6。协议 5 在握手时不匹配，服务端与客户端需一起升级。

## 双端及换世界

两个离线身份通过回环 TCP 连接隔离专服。AtlasAuthor 有权限 4，AtlasPlayer 为普通生存玩家。共用 foundation 夹具中 bay 始终可见，archive 锁定。普通端先选区，作者通过正式消息发布两个采样。期间没有发放许可证或切换解锁。另一个普通身份 AtlasReturn 在同一个客户端进程按 A → B → A 重连，两个世界使用相同区域 ID，B 无已发布底图。

```text
visible=[bay]
AtlasPlayer received visible sample, no locked sample; 正在生成底图 · 1 个采样点
AreaPublishReceipt[operationId=b9c77382-4161-47cf-99e7-689ec670091a, areaId=bay, outcome=PUBLISHED, currentRevision=040af700-ed6e-4707-ab27-299dff15e6a4, reason=]
same bay id; unpublished, zero samples
returned to published bay; visible sample restored, hidden sample absent
```

底图发布通过测试探针调用正式网络入口，未覆盖手工点击工作台。测试客户端是不同进程和账号，Forge 开发启动器使用同一个临时 run 目录。首次作者本地装载因测试快照用了对象形式的顶点而告警，作者随后收到正常区域几何；换世界前已将测试服夹具改成数组顶点。未使用 F 盘发行实例。隔离目录 build 中 live3-AtlasAuthor.log、live3-AtlasPlayer.log、live-world-return.log 和两份专服日志保留原始记录。

## 自动化与接线

`-I tools/publish-check.gradle verifyPublishVersions` 复核生产编解码、两种可见载荷、1200 个空闲 tick 无排队上传、双作者冲突、成功回执持久去重、重新读盘与显式恢复。build、verifyTerrain、verifyProjectBundle 均通过；落日旧包在异名世界重导出后 17 个载荷逐字节一致。

04 交会点为 AreaTerrainMessage.previewPrepared 和 storePrepared，输入为授权作者、区域 ID 和 TerrainSurvey。04 的原生任务瓦片还需要在最终接线时投影到 TerrainSurvey。09 将 PublishClient.lastReceipt() 接入工作台，并将准备操作的旧“自动发布”文案替换为草稿待发布。协议 6 同步升级两端后复测运行中撤权、真实采样草稿与美化、局部楼层。回退时使用升级前的服务端和客户端模组及其同批世界备份。
