import java.awt.geom.Area;
import java.awt.geom.Path2D;
import java.awt.geom.PathIterator;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Scanner;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Element;

// Build-time conversion only. Preserve each drawable's fill rule with oriented contours.
class QuickSwitchIcons {
    static final String[] actions = {
        "notifications", "quick_settings", "lock_screen", "screenshot", "home", "recents",
        "recognize_screen", "xiaoai", "floating_window", "scroll_top", "disabled", "back"
    };

    static Area parse(Element element) {
        var path = new Path2D.Double("evenOdd".equals(element.getAttribute("android:fillType"))
                ? Path2D.WIND_EVEN_ODD : Path2D.WIND_NON_ZERO);
        var data = element.getAttribute("android:pathData").replaceAll("([A-Za-z])", " $1 ");
        try (var tokens = new Scanner(data).useDelimiter("[,\\s]+").useLocale(java.util.Locale.ROOT)) {
            while (tokens.hasNext()) {
                String op = tokens.next();
                switch (op) {
                    case "M" -> path.moveTo(tokens.nextDouble(), tokens.nextDouble());
                    case "L" -> path.lineTo(tokens.nextDouble(), tokens.nextDouble());
                    case "H" -> path.lineTo(tokens.nextDouble(), path.getCurrentPoint().getY());
                    case "V" -> path.lineTo(path.getCurrentPoint().getX(), tokens.nextDouble());
                    case "C" -> path.curveTo(tokens.nextDouble(), tokens.nextDouble(), tokens.nextDouble(),
                            tokens.nextDouble(), tokens.nextDouble(), tokens.nextDouble());
                    case "Z" -> path.closePath();
                    default -> throw new IllegalArgumentException("Unsupported vector command " + op);
                }
            }
        }
        return new Area(path);
    }

    public static void main(String[] args) throws Exception {
        var xml = DocumentBuilderFactory.newInstance().newDocumentBuilder();
        var output = Path.of(args[1]);
        Files.createDirectories(output.getParent());
        var data = new java.io.StringWriter();
        try (var out = new PrintWriter(data)) {
            out.println("struct Command { char op; float points[6]; };");
            for (var name : actions) {
                var file = Path.of(args[0], "ic_quick_switch_" + name + ".xml");
                var vector = xml.parse(file.toFile()).getDocumentElement();
                if (!"28".equals(vector.getAttribute("android:viewportWidth")) ||
                    !"28".equals(vector.getAttribute("android:viewportHeight")))
                    throw new IllegalArgumentException(file.toString());
                var paths = vector.getElementsByTagName("path");
                var shape = new Area();
                for (int i = 0; i < paths.getLength(); ++i) shape.add(parse((Element) paths.item(i)));
                if (shape.isEmpty()) throw new IllegalArgumentException(file.toString());
                out.println("constexpr Command icon_" + name + "[] = {");
                float[] points = new float[6];
                for (var it = shape.getPathIterator(null); !it.isDone(); it.next()) {
                    int op = it.currentSegment(points);
                    if (op == PathIterator.SEG_QUADTO) throw new IllegalArgumentException(name);
                    out.print("    {'" + "MLQCZ".charAt(op) + "', {");
                    int count = op == PathIterator.SEG_CLOSE ? 0 : op == PathIterator.SEG_CUBICTO ? 6 : 2;
                    for (int j = 0; j < count; ++j) out.print(points[j] + "f, ");
                    out.println("}},");
                }
                out.println("};");
            }
            out.println("constexpr std::span<const Command> icons[] = { {},");
            for (String name : actions) out.println("    icon_" + name + ",");
            out.println("};");
        }
        Files.writeString(output, data.toString());
    }
}
