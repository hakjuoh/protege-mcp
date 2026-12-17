# OTTR conformance against Lutra

Differential cases for the OTTR engine (`core/.../template/ottr`). Each case is an stOTTR instance file
(`X.stottr`) and, when it needs template definitions, a library file (`X.lib`). The cases were written for this
project; Lutra itself (LGPL-2.1, Java 21) is **not** bundled or linked: build it separately and point
`LUTRA_JAR` at it.

```bash
LUTRA_JAR=/path/to/lutra.jar JAVA=/path/to/java21/bin/java conformance/ottr-lutra/run.sh /tmp/lutra-out
mvn -o -pl core test -Dtest=LutraTripleDifferentialProbeTest -Dlutra.dirs=/tmp/lutra-out
```

The probe reports, per case, `SAME` (the expansions are isomorphic RDF graphs), `both-reject`, `UNSUPPORTED`
(Lutra accepts, this engine rejects) and `OVER-ACCEPT` (the opposite). `DIFFER` and `OVER-ACCEPT` are
conformance bugs; `UNSUPPORTED` is acceptable only for documented gaps (separate template libraries).
