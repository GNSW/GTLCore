# GTL 终端附属模组接入

## 注册应用

在附属模组的 MOD 事件总线上分别监听两种初始化事件。两端用同一个带命名空间的 ID 注册一次。ID 最长 128 个字符，快捷槽按 ID 保存，发布后应保持不变。

```java
// 公共初始化类
import org.gtlcore.gtlcore.common.item.TerminalShortcuts;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;

public final class AddonCommon {
    public static final ResourceLocation ID = new ResourceLocation("example", "planner");

    public static void setup(FMLCommonSetupEvent event) {
        TerminalShortcuts.register(ID);
    }
}
```

将下列类放在客户端，只在 Dist.CLIENT 绑定监听器。图标使用 44 × 44 的局部坐标。应用会出现在主页和快捷列表，分配到快捷槽后也会显示在轮盘中。

```java
import org.gtlcore.gtlcore.client.terminal.TerminalApps;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.network.chat.Component;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;

public final class AddonClient {
    public static void setup(FMLClientSetupEvent event) {
        event.enqueueWork(AddonClient::register);
    }

    static void register() {
        var title = Component.translatable("example.planner.title");
        var hint = Component.translatable("example.planner.hint");
        TerminalApps.register(new TerminalApps.App(AddonCommon.ID.toString(), title, hint,
                (g, hover) -> g.renderOutline(4, 4, 36, 36, hover ? 0xFFFFFFFF : 0xFF77E0C6),
                home -> Minecraft.getInstance().setScreen(new ConfirmScreen(
                        ignored -> Minecraft.getInstance().setScreen(home), title, hint)), true));
    }
}
```

示例用确认页演示返回主页。最后一个参数为 true 时，选中该快捷槽后右键空气直接打开应用，潜行右键空气返回主页。为 false 时，右键空气始终打开主页。涉及世界修改时，附属模组应在服务端校验玩家权限和操作目标。

主页长按图标约 0.3 秒可拖动，松开后移至空格或与另一个应用交换位置，拖动期间可滚轮翻页。布局由客户端按应用 ID 保存，快捷槽的绑定不随之更改。终端设置中的恢复默认也会清除手动布局。

轮盘的“不配置快捷功能”使用 `TerminalShortcuts.NONE`（−1），仅表示未选中快捷功能。四个可分配槽仍为 0 至 3。附属模组读取 `selected()` 后可直接调用 `shortcut(index)`，未选中时返回空字符串。使用数组索引前应检查范围。

## 扩展搭建和拆除

在 Forge 事件总线上订阅 `TerminalBuildEvent`。事件在逻辑服务端通过玩家和目标位置权限检查、识别出多方块控制器后触发。可以通过 `getContext()` 获取玩家与点击位置，通过 `getController()` 判断是否属于自己的机器。下面的示例只对带有指定标记的控制器禁止替换。

```java
import org.gtlcore.gtlcore.api.event.TerminalBuildEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;

public final class AddonBuild {
    @SubscribeEvent
    public static void beforeBuild(TerminalBuildEvent event) {
        var context = event.getContext();
        var entity = context.getLevel().getBlockEntity(context.getClickedPos());
        if (entity == null || !entity.getPersistentData().getBoolean("example:keep_blocks")) return;
        var settings = event.getSettings();
        if (!settings.isDismantleMode()) settings.setReplaceMode(false);
    }
}
```

设置对象仅供本次操作使用。若附属模组已自行处理，调用 `event.setCanceled(true)` 即可消耗本次交互并跳过默认操作。没有取消时终端继续执行默认流程。请勿在监听器中递归调用终端的使用方法。
