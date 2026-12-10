package top.mrxiaom.hologram.vector.armlab.skin;

import com.google.gson.JsonArray;
import com.google.gson.JsonParser;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;

/** 一次下载同时生成左右手的色表。回退色表可离线读取，不需要下载 Steve 皮肤。 */
public record ArmSkin(ArmPixels right, ArmPixels left) {
    public ArmPixels arm(ArmPixels.Side side) {
        return side == ArmPixels.Side.LEFT ? left : right;
    }

    static ArmSkin fromSkin(BufferedImage image, boolean slim) {
        return new ArmSkin(ArmPixels.fromSkin(image, slim, ArmPixels.Side.RIGHT),
                ArmPixels.fromSkin(image, slim, ArmPixels.Side.LEFT));
    }

    public static ArmSkin pattern(ArmPixels.Model model) {
        return new ArmSkin(ArmPixels.pattern(model, ArmPixels.Side.RIGHT), ArmPixels.pattern(model, ArmPixels.Side.LEFT));
    }

    public static ArmSkin loadSteve() {
        try (var stream = ArmSkin.class.getResourceAsStream("steve-arms.json")) {
            if (stream == null) throw new IOException("缺少 Steve 手臂色表");
            var json = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
            return new ArmSkin(readClassic(json.getAsJsonArray("right")), readClassic(json.getAsJsonArray("left")));
        } catch (IOException | RuntimeException e) {
            throw new IllegalStateException("无法读取内置 Steve 手臂色表", e);
        }
    }

    private static ArmPixels readClassic(JsonArray array) {
        var colors = new ArrayList<Integer>(array.size());
        for (var value : array) {
            int rgb = value.getAsInt();
            if (rgb < 0 || rgb > 0xffffff) throw new IllegalArgumentException("必须使用 24 位 RGB 颜色");
            colors.add(rgb);
        }
        return new ArmPixels(ArmPixels.Model.CLASSIC, colors);
    }
}
