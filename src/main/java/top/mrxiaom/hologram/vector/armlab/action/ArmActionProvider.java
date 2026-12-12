package top.mrxiaom.hologram.vector.armlab.action;

import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import top.mrxiaom.hologram.vector.armlab.session.ArmSessions;

import java.util.List;

/**
 * 通过 META-INF/services 注册带无参构造器的实现。每个插件实例只创建一次提供器，
 * 每次激活再由 create 返回独立动作。需要处理未激活时的事件可同时实现 Bukkit Listener。
 */
public interface ArmActionProvider extends AutoCloseable {
    enum Trigger { MANUAL, HELD, SWAP }

    String id();
    default Trigger trigger() { return Trigger.MANUAL; }

    /** 匹配实际主手物品；可能每刻调用，不修改或保留物品引用。 */
    boolean matches(ItemStack item);

    /** 匹配后再验证启动条件。非空的原因会在显式启动时告知玩家。 */
    default String blocked(Player player) { return null; }

    ArmAction create(ArmActionContext context);

    /** 参数含子命令本身。返回 false 让其他提供器继续尝试（例如多个动作共用 give）。 */
    default boolean command(ArmSessions sessions, Player player, List<String> args) { return false; }
    default List<String> complete(List<String> args) { return List.of(); }
    default List<String> help() { return List.of(); }
    @Override default void close() { }
}
