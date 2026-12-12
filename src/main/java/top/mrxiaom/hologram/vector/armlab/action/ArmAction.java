package top.mrxiaom.hologram.vector.armlab.action;

import org.bukkit.event.Event;
import top.mrxiaom.hologram.vector.armlab.skin.ArmSkin;

/** 每次激活独占一个实例。回调在玩家任务/输入中串行执行，不要自行再注册计时器。 */
public interface ArmAction {
    /** 在此生成展示，不要在构造器内发包。即使此方法抛出异常也会进入 stop。 */
    void start();

    /** 返回 false 自然结束。启动当刻不会同时推进第一帧。 */
    boolean tick();

    /** 输入由动作自行决定是否取消；挥手、潜行仅供观察。 */
    default void input(Event event) { }

    /** 可选的预览操作。 */
    default boolean swing() { return false; }

    /** 真实皮肤异步就绪时原地换肤；诊断皮肤不触发此回调。 */
    default void skinChanged(ArmSkin skin) { }

    /** 成功换栏时可发收纳帧，返回还需保留展示的 tick 数。期间不再接收输入。 */
    default int stow() { return 0; }

    /** 会话负责移除展示；此处只需释放动作持有的额外状态。断线时不得发包。 */
    default void stop(boolean connected) { }
}
