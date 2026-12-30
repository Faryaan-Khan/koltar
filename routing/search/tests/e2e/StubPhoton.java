// Stand-in for photon.jar used only by tests/e2e/run.sh: answers /api and /reverse
// from photon_data/features.json so the image, build.sh and the resolver can be
// exercised without the real index. Accepts Photon's command-line flags.
import com.sun.net.httpserver.HttpServer;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class StubPhoton {
    record Feature(String json, String name, double lat, double lon) {}

    static String fold(String s) {
        String n = Normalizer.normalize(s, Normalizer.Form.NFKD).replaceAll("\\p{M}", "");
        return n.toLowerCase().replaceAll("[^0-9a-z]+", " ").trim();
    }

    public static void main(String[] args) throws Exception {
        Map<String, String> opts = new HashMap<>();
        for (int i = 0; i < args.length; i++) {
            if (args[i].startsWith("-") && i + 1 < args.length && !args[i + 1].startsWith("-")) {
                opts.put(args[i], args[++i]);
            }
        }
        Path data = Path.of(opts.getOrDefault("-data-dir", "."), "photon_data", "features.json");
        String text = Files.readString(data);
        List<Feature> features = new ArrayList<>();
        Matcher m = Pattern.compile("\\{\"type\": \"Feature\".*?\\}\\}").matcher(text);
        Pattern name = Pattern.compile("\"name\": \"([^\"]*)\"");
        Pattern coords = Pattern.compile("\"coordinates\": \\[([-0-9.]+), ([-0-9.]+)\\]");
        while (m.find()) {
            String f = m.group();
            Matcher n = name.matcher(f), c = coords.matcher(f);
            if (n.find() && c.find()) {
                features.add(new Feature(f, n.group(1), Double.parseDouble(c.group(2)), Double.parseDouble(c.group(1))));
            }
        }
        int port = Integer.parseInt(opts.getOrDefault("-listen-port", "2322"));
        HttpServer server = HttpServer.create(new InetSocketAddress(opts.getOrDefault("-listen-ip", "0.0.0.0"), port), 0);
        server.createContext("/", exchange -> {
            Map<String, String> q = new HashMap<>();
            String raw = exchange.getRequestURI().getRawQuery();
            if (raw != null) {
                for (String part : raw.split("&")) {
                    String[] kv = part.split("=", 2);
                    q.put(URLDecoder.decode(kv[0], StandardCharsets.UTF_8),
                          kv.length > 1 ? URLDecoder.decode(kv[1], StandardCharsets.UTF_8) : "");
                }
            }
            List<Feature> out = new ArrayList<>();
            String path = exchange.getRequestURI().getPath();
            if (path.equals("/api")) {
                String[] words = fold(q.getOrDefault("q", "")).split(" ");
                for (Feature f : features) {
                    String folded = " " + fold(f.name());
                    boolean all = true;
                    for (String w : words) all &= folded.contains(" " + w);
                    if (all) out.add(f);
                }
            } else if (path.equals("/reverse")) {
                double lat = Double.parseDouble(q.get("lat")), lon = Double.parseDouble(q.get("lon"));
                features.stream()
                    .min((a, b) -> Double.compare(Math.hypot(a.lat() - lat, a.lon() - lon), Math.hypot(b.lat() - lat, b.lon() - lon)))
                    .ifPresent(out::add);
            }
            StringBuilder body = new StringBuilder("{\"type\": \"FeatureCollection\", \"features\": [");
            for (int i = 0; i < out.size(); i++) body.append(i > 0 ? ", " : "").append(out.get(i).json());
            byte[] bytes = body.append("]}").toString().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(path.equals("/api") || path.equals("/reverse") ? 200 : 404, bytes.length);
            try (OutputStream os = exchange.getResponseBody()) { os.write(bytes); }
        });
        server.start();
        System.out.println("stub photon listening on " + port);
    }
}
