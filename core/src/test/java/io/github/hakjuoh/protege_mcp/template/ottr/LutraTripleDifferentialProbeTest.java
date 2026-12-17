package io.github.hakjuoh.protege_mcp.template.ottr;

import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.apache.jena.graph.Graph;
import org.apache.jena.riot.Lang;
import org.apache.jena.riot.RDFDataMgr;
import org.apache.jena.sparql.graph.GraphFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import io.github.hakjuoh.protege_mcp.template.TemplateDiagnostic;

/**
 * Opt-in differential probe: compares the OTTR expander's RDF output with the Lutra reference implementation's
 * expansion (produced out of tree) for every case in {@code -Dlutra.dirs=dir1,dir2}. Each case is X.stottr
 * (instances), optional X.lib (template definitions), X.status (ACCEPT|REJECT) and X.out (Lutra's Turtle).
 */
@EnabledIfSystemProperty(named = "lutra.dirs", matches = ".+")
class LutraTripleDifferentialProbeTest {

    @Test
    void report() throws Exception {
        StringBuilder out = new StringBuilder("\n=== LUTRA TRIPLE DIFFERENTIAL ===\n");
        int same = 0;
        int total = 0;
        for (String d : System.getProperty("lutra.dirs").split(",")) {
            Path dir = Path.of(d);
            List<Path> cases;
            try (Stream<Path> s = Files.list(dir)) {
                cases = s.filter(p -> p.toString().endsWith(".stottr")).sorted().collect(Collectors.toList());
            }
            for (Path f : cases) {
                String name = f.getFileName().toString().replace(".stottr", "");
                total++;
                boolean lutraAccepts = Files.readString(dir.resolve(name + ".status")).trim().equals("ACCEPT");
                List<TemplateDiagnostic> diags = new ArrayList<>();
                Graph ours = null;
                try {
                    List<OttrModel.Program> libs = new ArrayList<>();
                    Path lib = dir.resolve(name + ".lib");
                    if (Files.exists(lib) && Files.readString(lib).contains("::")) {
                        libs.add(StOttrParser.parse(Files.readString(lib), Map.of(), diags));
                    }
                    OttrModel.Program prog = StOttrParser.parse(Files.readString(f), Map.of(), diags);
                    boolean parseOk = diags.stream().noneMatch(x -> x.severity()
                            == io.github.hakjuoh.protege_mcp.contracts.FindingSeverity.ERROR);
                    if (parseOk) {
                        OttrExpander.Result r = OttrExpander.expand(prog, libs, diags);
                        if (r.success()) {
                            ours = GraphFactory.createDefaultGraph();
                            for (var t : r.triples()) {
                                ours.add(t);
                            }
                        }
                    }
                } catch (RuntimeException e) {
                    diags.add(TemplateDiagnostic.error("CRASH", e.toString(), 0, 0, null, null, null));
                }
                String verdict;
                String detail = "";
                if (!lutraAccepts && ours == null) {
                    verdict = "both-reject";
                } else if (lutraAccepts && ours == null) {
                    verdict = "UNSUPPORTED";
                    detail = diags.stream().map(TemplateDiagnostic::code).distinct().toList() + " "
                            + diags.stream().map(TemplateDiagnostic::message).findFirst().orElse("");
                } else if (!lutraAccepts) {
                    verdict = "OVER-ACCEPT";
                } else {
                    String ttl = Files.readString(dir.resolve(name + ".out"));
                    int i = ttl.indexOf("PREFIX");
                    Graph theirs = GraphFactory.createDefaultGraph();
                    RDFDataMgr.read(theirs, new StringReader(i >= 0 ? ttl.substring(i) : ttl), null, Lang.TURTLE);
                    if (theirs.isIsomorphicWith(ours)) {
                        verdict = "SAME";
                        same++;
                    } else {
                        verdict = "DIFFER";
                        detail = "lutra=" + theirs.size() + " ours=" + ours.size();
                    }
                }
                out.append(String.format("%-12s %-28s %s%n", verdict, dir.getFileName() + "/" + name, detail));
            }
        }
        out.append("SAME ").append(same).append(" / ").append(total).append('\n');
        System.out.println(out);
    }
}
