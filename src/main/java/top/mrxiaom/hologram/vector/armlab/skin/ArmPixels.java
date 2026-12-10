package top.mrxiaom.hologram.vector.armlab.skin;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;

/** 一只手臂的 RGB 色表；构建顺序与资源包的 tintindex 相同。 */
public record ArmPixels(Model model, List<Integer> colors) {
    public enum Side { RIGHT, LEFT }

    public enum Model {
        CLASSIC(4, "classic"), SLIM(3, "slim");

        final int width;
        final String suffix;

        Model(int width, String suffix) {
            this.width = width;
            this.suffix = suffix;
        }

        public int width() { return width; }

        public String suffix() { return suffix; }

        public int colorCount() {
            return 2 * (width * 12 + 4 * 12 + width * 4);
        }
    }

    public ArmPixels {
        colors = List.copyOf(colors);
        if (colors.size() != model.colorCount()) {
            throw new IllegalArgumentException("手臂颜色数与模型不符");
        }
    }

    private record Face(int u, int v, int width, int height) { }

    // 原版 ModelPart 的 WEST、NORTH、EAST、SOUTH、DOWN（上端）、UP（下端）。
    private static List<Face> faces(int w) {
        return List.of(new Face(0, 4, 4, 12), new Face(4, 4, w, 12), new Face(4 + w, 4, 4, 12),
                new Face(8 + w, 4, w, 12), new Face(4, 0, w, 4), new Face(4 + w, 0, w, 4));
    }

    public static ArmPixels fromSkin(BufferedImage image, boolean slim, Side side) {
        if (!validSize(image.getWidth(), image.getHeight())) {
            throw new IllegalArgumentException("皮肤尺寸必须是 64×64 或 64×32");
        }
        boolean legacy = image.getHeight() == 32;
        boolean mirror = legacy && side == Side.LEFT;
        boolean right = side == Side.RIGHT || legacy;
        Model model = slim && !legacy ? Model.SLIM : Model.CLASSIC;
        int baseU = right ? 40 : 32, baseV = right ? 16 : 48;
        int sleeveU = right ? 40 : 48, sleeveV = right ? 32 : 48;
        List<Integer> colors = new ArrayList<>(model.colorCount());
        List<Face> faces = faces(model.width);
        for (int i = 0; i < faces.size(); i++) {
            // 旧皮肤由右臂逐面水平翻转，WEST／EAST 还要互换。
            Face face = faces.get(mirror && (i == 0 || i == 2) ? 2 - i : i);
            for (int y = 0; y < face.height; y++) {
                for (int x = 0; x < face.width; x++) {
                    int u = face.u + (mirror ? face.width - 1 - x : x);
                    int v = face.v + y;
                    int base = image.getRGB(baseU + u, baseV + v);
                    int outer = legacy ? 0 : image.getRGB(sleeveU + u, sleeveV + v);
                    colors.add(flatten(base, outer));
                }
            }
        }
        return new ArmPixels(model, colors);
    }

    static boolean validSize(int width, int height) {
        return width == 64 && (height == 32 || height == 64);
    }

    private static int flatten(int base, int outer) {
        int alpha = outer >>> 24;
        if (alpha == 0) return base & 0xffffff;
        if (alpha == 255) return outer & 0xffffff;
        int result = 0;
        for (int shift = 0; shift < 24; shift += 8) {
            int a = (base >>> shift) & 255, b = (outer >>> shift) & 255;
            result |= ((a * (255 - alpha) + b * alpha + 127) / 255) << shift;
        }
        return result;
    }

    public static ArmPixels pattern(Model model, Side side) {
        int[] palette = {0xea5353, 0x54d65d, 0x477fff, 0xe9cc46, 0xec60bd, 0x40d7dd};
        List<Integer> colors = new ArrayList<>(model.colorCount());
        List<Face> faces = faces(model.width);
        for (int i = 0; i < faces.size(); i++) {
            Face face = faces.get(i);
            for (int y = 0; y < face.height; y++) {
                for (int x = 0; x < face.width; x++) {
                    // 左右臂的亮点在不同的角上，可用来检查镜像和上下方向。
                    if (y == 0 && x == (side == Side.RIGHT ? 0 : face.width - 1)) colors.add(0xffffff);
                    else colors.add((x + y) % 2 == 0 ? palette[i] : (palette[i] & 0xfefefe) >>> 1);
                }
            }
        }
        return new ArmPixels(model, colors);
    }
}
