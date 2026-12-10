package top.mrxiaom.hologram.vector.armlab.animation;

import top.mrxiaom.hologram.vector.armlab.skin.ArmPixels;

import java.util.List;

/** 原版展示插值的动作队列；不访问世界、背包或攻击逻辑。 */
public final class RifleMotion {
    private enum Action { IDLE, POSTURE, RECOIL, RELOAD }
    public static final int AIM_IN_TICKS = 3, AIM_OUT_TICKS = 1, BRACE_TICKS = 1;
    public static final int STOW_TICKS = 2, DRAW_TICKS = 4;

    private final ArmPixels.Side side;
    private RiflePose.Stance requested = RiflePose.Stance.HIP;
    private RiflePose.Stance stance = RiflePose.Stance.HIP;
    private Action action = Action.IDLE;
    private List<RiflePose.Keyframe> frames = List.of();
    private boolean recoiledThisTick;
    private int next;
    private int remaining;

    public RifleMotion(ArmPixels.Side side) {
        this.side = side;
    }

    public RiflePose idle() {
        return RiflePose.idle(side, stance);
    }

    public boolean zooming() {
        return requested == RiflePose.Stance.AIM && stance == RiflePose.Stance.AIM && !(action == Action.RELOAD && returning());
    }

    public RiflePose.Keyframe posture(boolean aiming, boolean sneaking) {
        requested = sneaking ? RiflePose.Stance.BRACE : aiming ? RiflePose.Stance.AIM : RiflePose.Stance.HIP;
        if (stance == requested) return null;
        // 护面按下或松开都优先于未播完的视觉动作；不让换装或上跳让 Shift 失去响应。
        boolean braceTransition = requested == RiflePose.Stance.BRACE || stance == RiflePose.Stance.BRACE;
        if (!braceTransition && (action == Action.RELOAD || action == Action.RECOIL) && returning()) return null;
        int ticks = braceTransition ? BRACE_TICKS : requested == RiflePose.Stance.AIM ? AIM_IN_TICKS : AIM_OUT_TICKS;
        stance = requested;
        return start(Action.POSTURE, List.of(new RiflePose.Keyframe(idle(), ticks)));
    }

    private boolean returning() {
        return next < frames.size();
    }

    public boolean canRecoil() {
        // Shift 可以打断上跳，但不能放过同一刻随后到达的挥手事件。
        return !recoiledThisTick && action != Action.RELOAD && action != Action.RECOIL;
    }

    public RiflePose.Keyframe recoil() {
        if (!canRecoil()) return null;
        recoiledThisTick = true;
        return start(Action.RECOIL, RiflePose.recoil(side, stance));
    }

    public RiflePose.Keyframe reload() {
        if (action == Action.RELOAD) return null;
        return start(Action.RELOAD, RiflePose.reload(side, false));
    }

    public RiflePose.Keyframe tick() {
        recoiledThisTick = false;
        if (action == Action.IDLE || --remaining > 0) return null;
        if (next >= frames.size()) {
            clearAction();
            return null;
        }
        return advance();
    }

    public void stop() {
        requested = stance = RiflePose.Stance.HIP;
        recoiledThisTick = false;
        clearAction();
    }

    private void clearAction() {
        action = Action.IDLE;
        frames = List.of();
    }

    private RiflePose.Keyframe start(Action action, List<RiflePose.Keyframe> frames) {
        this.action = action;
        this.frames = frames;
        next = 0;
        return advance();
    }

    private RiflePose.Keyframe advance() {
        var frame = frames.get(next++);
        // 按归位时的潜行和瞄准请求恢复，而不是固定回到动作开始时的姿态。
        if ((action == Action.RELOAD || action == Action.RECOIL) && !returning()) {
            stance = requested;
            frame = new RiflePose.Keyframe(idle(), frame.ticks(), frame.holdTicks());
        }
        remaining = frame.ticks() + frame.holdTicks();
        return frame;
    }
}
