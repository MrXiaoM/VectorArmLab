package top.mrxiaom.hologram.vector.armlab.example;

import top.mrxiaom.hologram.vector.armlab.skin.ArmPixels;
import top.mrxiaom.hologram.vector.armlab.skin.ArmSkin;

import java.util.List;

/** 示例之间只共享皮肤参数，不互相依赖。 */
final class PreviewSkin {
    static final List<String> OPTIONS = List.of("skin", "test-classic", "test-slim");

    private PreviewSkin() { }

    static ArmSkin pattern(String arg) {
        return arg.equals("skin") ? null : ArmSkin.pattern(arg.equals("test-slim") ? ArmPixels.Model.SLIM : ArmPixels.Model.CLASSIC);
    }
}
