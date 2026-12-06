import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import javax.imageio.ImageIO;

/** Checks the rendered tick endpoints in the 3840 × 2160, 640 dpi emulator captures. */
class TabRailCaptureTest {
    private static void check(Path directory, String page, String version, int expectedTop) throws IOException {
        Path path = directory.resolve(page + "-" + version + ".png");
        BufferedImage image = ImageIO.read(path.toFile());
        if (image == null || image.getWidth() != 3840 || image.getHeight() != 2160) {
            throw new AssertionError("Expected a 4K PNG at " + path);
        }
        // Sample inside the 10 dp left gutter's dashes and just outside them on the same scanline.
        int first = image.getHeight();
        int last = -1;
        for (int y = 304; y < image.getHeight(); y++) {
            if (brightness(image.getRGB(48, y)) - brightness(image.getRGB(38, y)) > 70) {
                first = Math.min(first, y);
                last = y;
            }
        }
        int expectedLast = expectedTop + 248 * 4 - 1;
        if (first != expectedTop || last != expectedLast) {
            throw new AssertionError(path + " has ticks at " + first + ".." + last
                    + ", expected " + expectedTop + ".." + expectedLast);
        }
        System.out.println(path.getFileName() + " ticks at " + first + ".." + last);
    }

    private static int brightness(int rgb) {
        return ((rgb >> 16) & 255) + ((rgb >> 8) & 255) + (rgb & 255);
    }

    public static void main(String[] args) throws IOException {
        Path directory = args.length == 0 ? Path.of(".") : Path.of(args[0]);
        for (String row : List.of("home", "movies", "shows", "letterboxd")) {
            check(directory, row, "before", 408);
            check(directory, row, "after", (2160 - 248 * 4) / 2);
        }
        for (String grid : List.of("my-lists-grid", "search")) {
            check(directory, grid, "before", 1128);
            check(directory, grid, "after", 1128);
        }
    }
}
