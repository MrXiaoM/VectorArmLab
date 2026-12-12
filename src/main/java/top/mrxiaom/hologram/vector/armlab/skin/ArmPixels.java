package top.mrxiaom.hologram.vector.armlab.skin;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;

/** 一只手臂的底层 RGB 和袖层 ARGB；顺序与资源包的 tintindex 相同。 */
public record ArmPixels(Model model, List<Integer> baseRgb, List<Integer> sleeveArgb) {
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

    public ArmPixels(Model model, List<Integer> baseRgb) {
        this(model, baseRgb, List.of());
    }

    public ArmPixels {
        baseRgb = List.copyOf(baseRgb);
        sleeveArgb = List.copyOf(sleeveArgb);
        int count = model.colorCount();
        if (baseRgb.size() != count || (!sleeveArgb.isEmpty() && sleeveArgb.size() != count)) {
            throw new IllegalArgumentException("手臂颜色数与模型不符");
        }
        if (sleeveArgb.stream().allMatch(argb -> (argb >>> 24) == 0)) {
            sleeveArgb = List.of();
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
        List<Integer> base = new ArrayList<>(model.colorCount());
        List<Integer> sleeve = new ArrayList<>(legacy ? 0 : model.colorCount());
        List<Face> faces = faces(model.width);
        for (int i = 0; i < faces.size(); i++) {
            // 旧皮肤由右臂逐面水平翻转，WEST／EAST 还要互换。
            Face face = faces.get(mirror && (i == 0 || i == 2) ? 2 - i : i);
            for (int y = 0; y < face.height; y++) {
                for (int x = 0; x < face.width; x++) {
                    int u = face.u + (mirror ? face.width - 1 - x : x);
                    int v = face.v + y;
                    base.add(image.getRGB(baseU + u, baseV + v) & 0xffffff);
                    if (!legacy) {
                        int outer = image.getRGB(sleeveU + u, sleeveV + v);
                        sleeve.add((outer >>> 24) == 0 ? 0 : outer);
                    }
                }
            }
        }
        return new ArmPixels(model, base, sleeve);
    }

    private static final int SLEEVE_ALPHA_MIN = 128;
    private static final ItemColors EMPTY_ITEM = new ItemColors(List.of(), List.of());

    /** 颜色先放半壳，主展示再附底层。没有半壳的副展示不发任何颜色。 */
    public record ItemColors(List<Boolean> flags, List<Integer> colors) { }

    public ItemColors itemColors(boolean rotated) {
        if (sleeveArgb.isEmpty()) return rotated ? EMPTY_ITEM : new ItemColors(List.of(), baseRgb);

        int count = model.colorCount();
        int half = count / 2;
        var flags = new ArrayList<Boolean>(half + 2);
        var colors = new ArrayList<Integer>(rotated ? half : half + count);
        flags.add(!rotated); // 绘制底层
        flags.add(true);     // 使用共享半壳；旧插件没有 flags[1]，继续走单层分支。
        boolean visible = false;
        for (int i = 0; i < half; i++) {
            int argb = sleeveArgb.get(sleeveIndex(i, rotated));
            boolean draw = (argb >>> 24) >= SLEEVE_ALPHA_MIN;
            flags.add(draw);
            colors.add(draw ? argb & 0xffffff : 0);
            visible |= draw;
        }
        if (!visible) return rotated ? EMPTY_ITEM : new ItemColors(List.of(), baseRgb);
        if (!rotated) colors.addAll(baseRgb);
        return new ItemColors(List.copyOf(flags), List.copyOf(colors));
    }

    // 生成器按原 tintindex 保留模型的 west、north 和两端靠 north 的半面。
    // 皮肤 UV 顺序中对应 WEST、SOUTH；绕模型中心转 180° 后取对侧，端面逐像素反序。
    private int sleeveIndex(int slot, boolean rotated) {
        int wideSide = 4 * 12;
        int narrowSide = model.width * 12;
        int sidePair = wideSide + narrowSide;
        if (slot < wideSide) return rotated ? sidePair + slot : slot;
        if (slot < sidePair) return rotated ? slot : sidePair + slot;

        int halfEnd = 2 * model.width;
        int endSlot = slot - sidePair;
        int start = 2 * sidePair + endSlot / halfEnd * (2 * halfEnd);
        int index = endSlot % halfEnd;
        return start + (rotated ? 2 * halfEnd - 1 - index : index);
    }

    static boolean validSize(int width, int height) {
        return width == 64 && (height == 32 || height == 64);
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
