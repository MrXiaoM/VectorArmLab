package top.mrxiaom.hologram.vector.armlab.scheduler;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;
import top.mrxiaom.hologram.vector.displays.api.IRunTask;

/** 每个任务归样例插件所有；Folia 上在玩家所属区域执行。 */
public interface PlayerTasks {
    void nextTick(Player player, Runnable action);

    IRunTask everyTick(Player player, Runnable action);

    static PlayerTasks create(JavaPlugin plugin) {
        try {
            Class.forName("io.papermc.paper.threadedregions.RegionizedServer", false, plugin.getClass().getClassLoader());
            return new Folia(plugin);
        } catch (ClassNotFoundException ignored) {
            return new PlayerTasks() {
                @Override
                public void nextTick(Player player, Runnable action) {
                    Bukkit.getScheduler().runTask(plugin, action);
                }

                @Override
                public IRunTask everyTick(Player player, Runnable action) {
                    return Bukkit.getScheduler().runTaskTimer(plugin, action, 1L, 1L)::cancel;
                }
            };
        }
    }

    record Folia(Plugin plugin) implements PlayerTasks {
        @Override
        public void nextTick(Player player, Runnable action) {
            player.getScheduler().run(plugin, task -> action.run(), null);
        }

        @Override
        public IRunTask everyTick(Player player, Runnable action) {
            var task = player.getScheduler().runAtFixedRate(plugin, ignored -> action.run(), null, 1L, 1L);
            return task == null ? () -> { } : () -> task.cancel();
        }
    }
}
