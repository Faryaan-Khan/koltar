// Stand-in for photon.jar used only by tests/e2e/run.sh, so build.sh, the image and
// the resolver can be exercised without the real Photon or export server.
//
//   import -import-file - [-country-codes cc,...] [-languages ...]
//       reads a JSON dump (one object per line) from standard input, checks the
//       parts of the dump format build.sh relies on (one NominatimDumpFile header,
//       first, version 0.1.0; Place records; Photon's place_id rule), keeps the
//       places of the given countries and writes ./photon_data/.
//   serve [-listen-ip IP] [-listen-port N]
//       answers /api and /reverse from ./photon_data/features.json.
//
// Like Photon 1.x it uses the photon_data folder of the working directory, and
// it refuses options it does not know.
import com.sun.net.httpserver.HttpServer;
import java.io.BufferedReader;
import java.io.InputStreamReader;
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
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class StubPhoton {
    record Feature(String json, String names, double lat, double lon) {}

    static final Set<String> IMPORT_FLAGS = Set.of("-import-file", "-country-codes", "-languages", "-extra-tags", "-j");
    static final Set<String> IMPORT_SWITCHES = Set.of("-full-geometries", "-reverse-only");
    static final Set<String> SERVE_FLAGS = Set.of("-listen-ip", "-listen-port", "-default-language", "-max-results");
    static final Set<String> SERVE_SWITCHES = Set.of();
    static final Pattern PLACE_ID = Pattern.compile("[0-9a-zA-Z_-]{1,60}");

    static String fold(String s) {
        String n = Normalizer.normalize(s, Normalizer.Form.NFKD).replaceAll("\\p{M}", "");
        return n.toLowerCase(Locale.ROOT).replaceAll("[^0-9a-z]+", " ").trim();
    }

    static Map<String, String> options(String[] args, Set<String> flags, Set<String> switches) {
        Map<String, String> opts = new HashMap<>();
        for (int i = 1; i < args.length; i++) {
            if (switches.contains(args[i])) {
                opts.put(args[i], "");
            } else if (flags.contains(args[i]) && i + 1 < args.length) {
                opts.put(args[i], args[++i]);
            } else {
                System.err.println("Unknown option or missing value: " + args[i]);
                System.exit(2);
            }
        }
        return opts;
    }

    static String field(Pattern p, String text) {
        Matcher m = p.matcher(text);
        return m.find() ? m.group(1) : null;
    }

    static void fail(String message) {
        System.err.println("import failed: " + message);
        System.exit(1);
    }

    static void importDump(Map<String, String> opts) throws Exception {
        if (!"-".equals(opts.get("-import-file"))) fail("expected -import-file -");
        Set<String> countries = opts.containsKey("-country-codes")
            ? Set.of(opts.get("-country-codes").toUpperCase(Locale.ROOT).split(",")) : null;

        Pattern type = Pattern.compile("^\\{\"type\":\"([A-Za-z]+)\"");
        Pattern version = Pattern.compile("\"version\":\"([^\"]*)\"");
        Pattern placeId = Pattern.compile("\"place_id\":\"([^\"]*)\"");
        Pattern objectType = Pattern.compile("\"object_type\":\"([^\"]*)\"");
        Pattern objectId = Pattern.compile("\"object_id\":(\\d+)");
        Pattern osmKey = Pattern.compile("\"osm_key\":\"([^\"]*)\"");
        Pattern osmValue = Pattern.compile("\"osm_value\":\"([^\"]*)\"");
        Pattern country = Pattern.compile("\"country_code\":\"([A-Za-z]{2})\"");
        Pattern centroid = Pattern.compile("\"centroid\":\\[([-0-9.]+),([-0-9.]+)\\]");
        Pattern nameBlock = Pattern.compile("\"name\":\\{([^}]*)\\}");
        Pattern nameValue = Pattern.compile("\"(name|name:[a-z]+|alt_name)\":\"([^\"]*)\"");
        Pattern city = Pattern.compile("\"address\":\\{[^}]*\"city\":\"([^\"]*)\"");

        List<String> out = new ArrayList<>();
        int lineNo = 0, headers = 0, places = 0;
        try (BufferedReader in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8))) {
            for (String line; (line = in.readLine()) != null; ) {
                lineNo++;
                line = line.strip();
                if (line.isEmpty()) continue;
                String docType = field(type, line);
                if (docType == null) fail("line " + lineNo + " is not a dump record");
                if (headers == 0) {
                    if (!docType.equals("NominatimDumpFile")) fail("the first record must be the NominatimDumpFile header");
                    if (!"0.1.0".equals(field(version, line))) fail("header version must be 0.1.0");
                    headers++;
                    continue;
                }
                if (docType.equals("NominatimDumpFile")) fail("second NominatimDumpFile header at line " + lineNo);
                if (!docType.equals("Place")) continue;  // CountryInfo and unknown types
                String id = field(placeId, line);
                if (id != null && !PLACE_ID.matcher(id).matches()) fail("bad place_id at line " + lineNo);
                Matcher c = centroid.matcher(line);
                if (!c.find()) fail("Place without centroid at line " + lineNo);
                String cc = field(country, line);
                if (countries != null && (cc == null || !countries.contains(cc.toUpperCase(Locale.ROOT)))) continue;
                String block = field(nameBlock, line);
                if (block == null) continue;
                String name = null;
                List<String> names = new ArrayList<>();
                Matcher n = nameValue.matcher(block);
                while (n.find()) {
                    if (n.group(1).equals("name")) name = n.group(2);
                    for (String part : n.group(2).split(";")) names.add(part);
                }
                if (name == null) continue;
                String cityName = field(city, line);
                out.add("{\"type\": \"Feature\", \"geometry\": {\"type\": \"Point\", \"coordinates\": ["
                    + c.group(1) + ", " + c.group(2) + "]}, \"properties\": {\"osm_type\": \""
                    + field(objectType, line) + "\", \"osm_id\": " + field(objectId, line)
                    + ", \"osm_key\": \"" + field(osmKey, line) + "\", \"osm_value\": \"" + field(osmValue, line)
                    + "\", \"name\": \"" + name + "\", \"countrycode\": \"" + cc.toUpperCase(Locale.ROOT) + "\""
                    + (cityName != null ? ", \"city\": \"" + cityName + "\"" : "")
                    + ", \"_names\": \"" + String.join(";", names) + "\"}}");
                places++;
            }
        }
        if (headers == 0) fail("empty dump");
        Path data = Path.of("photon_data");
        Files.createDirectories(data.resolve("node_1"));
        // Like the real database, leave lock files behind; the build must remove them.
        Files.writeString(data.resolve("node_1").resolve("node.lock"), "");
        Files.createDirectories(data.resolve("node_1").resolve("indices/0/index"));
        Files.writeString(data.resolve("node_1").resolve("indices/0/index/write.lock"), "");
        Files.writeString(data.resolve("features.json"),
            "{\"type\": \"FeatureCollection\", \"features\": [\n" + String.join(",\n", out) + "\n]}\n");
        System.out.println("stub photon imported " + places + " places");
    }

    static void serve(Map<String, String> opts) throws Exception {
        Path data = Path.of("photon_data");
        if (!Files.isDirectory(data.resolve("node_1"))) {
            System.err.println("OpenSearch database not found in " + data.toAbsolutePath());
            System.exit(1);
        }
        String text = Files.readString(data.resolve("features.json"));
        List<Feature> features = new ArrayList<>();
        Matcher m = Pattern.compile("\\{\"type\": \"Feature\".*?\\}\\}").matcher(text);
        Pattern name = Pattern.compile("\"name\": \"([^\"]*)\"");
        Pattern names = Pattern.compile("\"_names\": \"([^\"]*)\"");
        Pattern coords = Pattern.compile("\"coordinates\": \\[([-0-9.]+), ([-0-9.]+)\\]");
        while (m.find()) {
            String f = m.group();
            Matcher n = name.matcher(f), all = names.matcher(f), c = coords.matcher(f);
            if (n.find() && c.find()) {
                String searchable = all.find() ? all.group(1) : n.group(1);
                String json = f.replaceAll(", \"_names\": \"[^\"]*\"", "");
                features.add(new Feature(json, searchable, Double.parseDouble(c.group(2)), Double.parseDouble(c.group(1))));
            }
        }
        int port = Integer.parseInt(opts.getOrDefault("-listen-port", "2322"));
        HttpServer server = HttpServer.create(new InetSocketAddress(opts.getOrDefault("-listen-ip", "127.0.0.1"), port), 0);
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
                    for (String candidate : f.names().split(";")) {
                        String folded = " " + fold(candidate);
                        boolean every = true;
                        for (String w : words) every &= folded.contains(" " + w);
                        if (every) {
                            out.add(f);
                            break;
                        }
                    }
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

    public static void main(String[] args) throws Exception {
        String command = args.length > 0 ? args[0] : "";
        switch (command) {
            case "import" -> importDump(options(args, IMPORT_FLAGS, IMPORT_SWITCHES));
            case "serve" -> serve(options(args, SERVE_FLAGS, SERVE_SWITCHES));
            default -> {
                System.err.println("Usage: photon.jar <import|serve> [options]; got '" + command + "'");
                System.exit(2);
            }
        }
    }
}
