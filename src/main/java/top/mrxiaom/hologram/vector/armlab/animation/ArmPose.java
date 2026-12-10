package top.mrxiaom.hologram.vector.armlab.animation;

import com.github.retrooper.packetevents.util.Quaternion4f;
import com.github.retrooper.packetevents.util.Vector3f;
import org.joml.Quaternionf;
import top.mrxiaom.hologram.vector.armlab.skin.ArmPixels;

import java.util.List;

/** 视角局部坐标：+X 向右、+Y 向上，-Z 在镜头前。以靠近镜头的肩端为动画枢轴。 */
public record ArmPose(Vector3f translation, Quaternion4f rotation) {
    // 绕眼点同时缩小模型和位移，屏幕上的 X/-Z、Y/-Z 不变。
    // 现有关键帧的最近角点约为 0.0704 格，离 0.05 格近裁剪面仍有约 0.02 格余量。
    private static final float NEAR_FACTOR = 0.48f;
    public static final float SCALE = 0.84f * NEAR_FACTOR;
    static final float HALF_LENGTH = 6.0f / 16.0f * SCALE;

    public record Keyframe(ArmPose pose, int ticks) { }

    public static ArmPose idle(ArmPixels.Side side) {
        return pose(side, 0.42f, -0.41f, -0.25f, 113, 15);
    }

    public static List<Keyframe> swing(ArmPixels.Side side) {
        return List.of(
                new Keyframe(pose(side, 0.43f, -0.44f, -0.24f, 103, 7), 2),
                new Keyframe(pose(side, 0.33f, -0.38f, -0.27f, 127, 34), 3),
                new Keyframe(idle(side), 4));
    }

    private static ArmPose pose(ArmPixels.Side side, float shoulderX, float shoulderY, float shoulderZ, float pitch, float yaw) {
        float sign = side == ArmPixels.Side.RIGHT ? 1 : -1;
        var rotation = new Quaternionf().rotationYXZ((float) Math.toRadians(sign * yaw), (float) Math.toRadians(pitch), 0);
        // 入参是参考大小下的肩端。NONE 模型以盒子中心为原点，扣除已缩放、旋转后的肩端偏心。
        var offset = rotation.transform(new org.joml.Vector3f(0, HALF_LENGTH, 0));
        return new ArmPose(new Vector3f(sign * shoulderX * NEAR_FACTOR - offset.x,
                shoulderY * NEAR_FACTOR - offset.y, shoulderZ * NEAR_FACTOR - offset.z),
                new Quaternion4f(rotation.x, rotation.y, rotation.z, rotation.w));
    }
}
