# AE2 图存储验证

在隔离的 Forge 1.20.1 专服中启用图存储和兼容读取，关闭影子模式。测试使用临时网络，不使用玩家存档。

## 运行

1. 在仓库根目录用 JDK 17 执行 `./gradlew -PvreVerification remapJar vreVerificationJar`。
2. 在测试服的 `mods` 里同时放入普通 GTLCore 和独立的 `gtlcore-vre-verification-0.1.0.jar`，安装对应的运行依赖。验证包只用于测试服。
3. 进入新建世界后，在服务端控制台依次执行下面的命令。等待区块加载后再启动测试。

```text
forceload add 64 64 80 80
execute positioned 64 128 64 run test run mixedstoragekeepsuniqueinventory
```

4. 检查日志中的 `GTL_STORAGE_GRAPH_PASS gtla=false`。装有 GTLAdditions 3.3-fix15 和 Kotlin for Forge 的环境使用 Java 21，再检查 `GTL_STORAGE_GRAPH_PASS gtla=true`。只看到服务端正常退出不能判定通过。

## 断言

- 真实普通盘被两个驱动器引用，子网再次挂载，读取、模拟提取和实际提取都只计一次。
- 未知来源与已知库存按键取较大值。精确查询遇到未证明的键保持输出不变，显示查询仅标记需要复核的键。安装 GTLAdditions 时，直接通过其库存缓存查询同一网络，检查外接来源调用次数。
- 检查普通盘插入和删除、33 个电路变体、驱动器过滤的并集、读取失败后的版本与重试、子网释放及重新挂接。
- 优先级遍历先取直连盘，再访问空子网。外部回调向子网补入 5 个后，第二条路径必须取到新货。总计收到 7 个，两盘余额均为零。
- 测试使用内存中的 AE2 服务和盘。实际机器负载、多人同时存取和长期 tick 延迟需要另行测量。
