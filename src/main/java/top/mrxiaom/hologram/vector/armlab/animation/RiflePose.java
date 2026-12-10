package top.mrxiaom.hologram.vector.armlab.animation;

import com.github.retrooper.packetevents.util.Quaternion4f;
import org.joml.Matrix3f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import top.mrxiaom.hologram.vector.armlab.skin.ArmPixels;

import java.util.List;

/** 道具在眼点局部空间中的四件套。枪身、弹夹和皮肤始终是不同的物品模型。 */
public record RiflePose(ArmPose primary, ArmPose support, ArmPose body, ArmPose magazine, float eyeScale) {
    // 以眼点为中心同时缩放模型和位移：同一 FOV 下透视不变，步行平移引起的偏移随深度降低。
    // 瞄准额外拉远，抵消视野收窄和后照门较近所放大的晃动。
    private static final float HIP_DEPTH = 2.40f;
    private static final float SIGHT_DEPTH = 6.40f;
    // 护面在更近的镜头构图下仍留出臂端的裁剪余量，模型和偏移等比缩放。
    private static final float BRACE_DEPTH = 3.35f;
    private static final float REFERENCE_ARM_SCALE = .38f;
    private static final float REFERENCE_PROP_SCALE = .24f;
    private static final float HALF_ARM = REFERENCE_ARM_SCALE * 6 / 16;

    public float armScale() { return REFERENCE_ARM_SCALE * eyeScale; }
    public float propScale() { return REFERENCE_PROP_SCALE * eyeScale; }

    public enum Stance { HIP, AIM, BRACE }

    public record Keyframe(RiflePose pose, int ticks, int holdTicks) {
        public Keyframe(RiflePose pose, int ticks) {
            this(pose, ticks, 0);
        }
    }

    // 命名约定：眼点 +X 向右、+Y 向上、-Z 向前。右手为基准，角度单位为度。
    private record Hold(float x, float y, float z, float yaw, float pitch, float roll) {
        Hold recoil(float lift) {
            return new Hold(x + .004f, y + .015f, z + .018f, yaw - 1.2f, pitch + lift, roll - 1.6f);
        }
    }

    private static final Hold HIP = new Hold(.120f, -.097f, -.294f, 13, 3, -8);
    // 原点在模型的 (8,8,8)，后照门的槽与前准星中心位于 y ≈ 9.75。
    private static final Hold SIGHT = new Hold(0, -(9.75f - 8) * REFERENCE_PROP_SCALE / 16, -.302f, 0, 0, 0);
    // 前臂贴回脸侧：辅手一端明显更高，托部从主手侧贴近眼线，不做向前平递的对称姿势。
    private static final Hold BRACE = new Hold(.052f, .041f, -.140f, 84, 31, -11);
    private static final Hold CANT = new Hold(.066f, -.069f, -.317f, 26, 7, -19);
    private static final Hold OPEN = new Hold(.075f, -.066f, -.312f, 32, 9, -27);
    private static final Hold INSERT = new Hold(.060f, -.069f, -.315f, 23, 5, -16);

    // 在枪身局部空间拔出、对准插槽；离开道具后改用眼点局部空间，让弹夹和辅手一起从下缘出画。
    private record Magazine(float x, float y, float z, float roll, boolean atEye) { }
    private static final Magazine SEATED = new Magazine(0, 0, 0, 0, false);
    private static final Magazine EXTRACTED = new Magazine(-.046f, -.069f, .009f, -17, false);
    private static final Magazine OLD_OUT = new Magazine(-.18f, -.82f, -.230f, -29, true);
    private static final Magazine NEW_OUT = new Magazine(-.32f, -.81f, -.247f, 24, true);
    // 弹夹回到画面时，给更低的辅臂肩端留出近裁剪余量。
    private static final Magazine NEW_IN = new Magazine(-.174f, -.174f, -.342f, 17, true);
    private static final Magazine LINED_UP = new Magazine(-.009f, -.043f, .003f, 4, false);

    public static RiflePose idle(ArmPixels.Side side, boolean aiming) {
        return idle(side, aiming ? Stance.AIM : Stance.HIP);
    }

    public static RiflePose idle(ArmPixels.Side side, Stance stance) {
        return pose(side, hold(stance), 0, SEATED, depth(stance), stance);
    }

    public static RiflePose stowed(ArmPixels.Side side) {
        // 四件一起沉到画面下沿。保留 110° 视野下的出画余量，但别将大部分抬起时间耗在画外。
        var hip = idle(side, Stance.HIP);
        float below = -.73f * hip.eyeScale;
        return new RiflePose(lowered(hip.primary, below), lowered(hip.support, below),
                lowered(hip.body, below), lowered(hip.magazine, below), hip.eyeScale);
    }

    private static ArmPose lowered(ArmPose part, float below) {
        var t = part.translation();
        return new ArmPose(new com.github.retrooper.packetevents.util.Vector3f(t.getX(), t.getY() + below, t.getZ()), part.rotation());
    }

    public static List<Keyframe> recoil(ArmPixels.Side side, boolean aiming) {
        return recoil(side, aiming ? Stance.AIM : Stance.HIP);
    }

    public static List<Keyframe> recoil(ArmPixels.Side side, Stance stance) {
        float lift = switch (stance) {
            case HIP -> 11;
            case AIM -> 9;
            case BRACE -> 5;
        };
        return List.of(new Keyframe(pose(side, hold(stance).recoil(lift), 0, SEATED, depth(stance), stance), 1, 1),
                new Keyframe(idle(side, stance), 2));
    }

    public static List<Keyframe> reload(ArmPixels.Side side, boolean aiming) {
        return List.of(
                new Keyframe(pose(side, CANT, 1, SEATED, HIP_DEPTH), 4),
                new Keyframe(pose(side, OPEN, 1, EXTRACTED, HIP_DEPTH), 4),
                new Keyframe(pose(side, OPEN, 1, OLD_OUT, HIP_DEPTH), 6, 2),
                // 旧弹夹与辅手都出画后，在画外把同一个展示实体切到新弹夹的起点。
                new Keyframe(pose(side, OPEN, 1, NEW_OUT, HIP_DEPTH), 0, 3),
                new Keyframe(pose(side, OPEN, 1, NEW_IN, HIP_DEPTH), 6),
                new Keyframe(pose(side, INSERT, 1, LINED_UP, HIP_DEPTH), 4),
                new Keyframe(pose(side, CANT, 1, SEATED, HIP_DEPTH), 3),
                new Keyframe(idle(side, aiming), 5));
    }

    private static Hold hold(Stance stance) {
        return switch (stance) {
            case HIP -> HIP;
            case AIM -> SIGHT;
            case BRACE -> BRACE;
        };
    }

    private static float depth(Stance stance) {
        return switch (stance) {
            case HIP -> HIP_DEPTH;
            case AIM -> SIGHT_DEPTH;
            case BRACE -> BRACE_DEPTH;
        };
    }

    private static RiflePose pose(ArmPixels.Side side, Hold hold, float magazineGrip, Magazine mag, float eyeScale) {
        return pose(side, hold, magazineGrip, mag, eyeScale, Stance.HIP);
    }

    private static RiflePose pose(ArmPixels.Side side, Hold hold, float magazineGrip, Magazine mag, float eyeScale, Stance stance) {
        float sign = side == ArmPixels.Side.RIGHT ? 1 : -1;
        var center = new Vector3f(sign * hold.x, hold.y, hold.z);
        var body = new Quaternionf().rotationYXZ(rad(sign * hold.yaw), rad(hold.pitch), rad(sign * hold.roll));
        // 模型在 ItemDisplay 中已转过 Y 半圈。腰射恢复上一版较低的臂根和护木握点；瞄准保持当前握姿。
        var primaryHand = switch (stance) {
            case HIP -> point(body, center, sign * 1.38f, 5.95f, 4.76f);
            case AIM -> point(body, center, sign * 1.66f, 5.28f, 4.12f);
            case BRACE -> point(body, center, sign * .96f, 5.1f, -1.65f);
        };
        var forestock = stance == Stance.HIP ? point(body, center, -sign * .81f, 5.4f, 13.84f)
                : point(body, center, -sign * .65f, 5.88f, 15.85f);
        var offset = new Vector3f(sign * mag.x, mag.y, mag.z);
        var magazineTop = mag.atEye ? offset : point(body, center, 0, 6.35f, 9.77f).add(body.transform(offset));
        var magazine = (mag.atEye ? new Quaternionf() : new Quaternionf(body)).rotateZ(rad(sign * mag.roll));
        var magHand = magazine.transform(new Vector3f(-sign * 1.05f, -2.45f, 0).mul(REFERENCE_PROP_SCALE / 16)).add(magazineTop);
        var supportHand = forestock.lerp(magHand, magazineGrip);
        var primaryGuide = switch (stance) {
            case HIP -> new Vector3f(sign * .245f, -.358f, -.230f);
            case AIM -> new Vector3f(sign * .327f, -.278f, -.152f);
            case BRACE -> new Vector3f(sign * .133f, -.270f, -.120f);
        };
        var supportGuide = switch (stance) {
            case HIP -> new Vector3f(-sign * .236f, -.368f, -.280f);
            case AIM -> new Vector3f(-sign * .238f, -.199f, -.110f);
            // 保持抬高的握点，把臂根的导向略往前，避免换弹中途切入时扫进近裁剪面。
            case BRACE -> new Vector3f(-sign * .115f, -.190f, -.160f);
        };
        int primaryTwist = switch (stance) {
            case HIP -> -38;
            case AIM -> -55;
            case BRACE -> -35;
        };
        int supportTwist = switch (stance) {
            case HIP -> 46;
            case AIM -> 26;
            case BRACE -> 15;
        };
        return new RiflePose(
                arm(primaryHand, primaryGuide, sign * primaryTwist, eyeScale),
                arm(supportHand, supportGuide, sign * supportTwist, eyeScale),
                part(center, body, eyeScale), part(magazineTop, magazine, eyeScale), eyeScale);
    }

    private static Vector3f point(Quaternionf rotation, Vector3f position, float x, float y, float z) {
        return rotation.transform(new Vector3f(x, y - 8, 8 - z).mul(REFERENCE_PROP_SCALE / 16)).add(position);
    }

    private static ArmPose arm(Vector3f wrist, Vector3f shoulderGuide, float twist, float eyeScale) {
        // 原皮肤的肩端为模型 +Y；保持臂长，用腕点与肩方向确定握姿。
        var axis = shoulderGuide.sub(wrist).normalize();
        // ItemDisplay 绕 Y 转半圈后，皮肤内侧对应右臂 -X、左臂 +X。
        // 用屏幕横轴在手臂截面上的投影定滚转零点，避免肩端朝下时内外侧翻转。
        var right = new Vector3f(1, 0, 0).fma(-axis.x, axis);
        if (right.lengthSquared() < 1e-6f) right.set(0, 0, 1).fma(-axis.z, axis);
        right.normalize();
        var back = new Vector3f(right).cross(axis);
        var q = new Quaternionf().setFromNormalized(new Matrix3f(right, axis, back)).rotateY(rad(twist));
        return part(new Vector3f(wrist).fma(HALF_ARM, axis), q, eyeScale);
    }

    private static ArmPose part(Vector3f pos, Quaternionf q, float eyeScale) {
        return new ArmPose(new com.github.retrooper.packetevents.util.Vector3f(pos.x * eyeScale, pos.y * eyeScale, pos.z * eyeScale),
                new Quaternion4f(q.x, q.y, q.z, q.w));
    }

    private static float rad(float angle) {
        return (float) Math.toRadians(angle);
    }
}
