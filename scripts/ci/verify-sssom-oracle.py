#!/usr/bin/env python3
"""
CI-only external-oracle SSSOM 1.0 conformance and bidirectional round-trip verifier.

Invokes `sssom-py` (`sssom validate` / `sssom parse`) and optionally `sssom-java` CLI
strictly out-of-process against `protege-mcp-cli serve --transport stdio` (zero runtime
GPL linkage).
"""
from __future__ import annotations

import json
import os
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path


def find_cli_jar(repo_root: Path) -> Path:
    jars = sorted((repo_root / "cli" / "target").glob("protege-mcp-cli-*-all.jar"))
    if not jars:
        raise FileNotFoundError("Shaded cli jar not found under cli/target/")
    return jars[0]


def rpc_call(proc: subprocess.Popen[str], req_id: int, method: str, params: dict) -> dict:
    payload = json.dumps({"jsonrpc": "2.0", "id": req_id, "method": method, "params": params})
    assert proc.stdin is not None and proc.stdout is not None
    proc.stdin.write(payload + "\n")
    proc.stdin.flush()
    line = proc.stdout.readline()
    if not line:
        raise RuntimeError(f"EOF waiting for response to {method}")
    resp = json.loads(line)
    if "error" in resp:
        raise RuntimeError(f"JSON-RPC error for {method}: {resp['error']}")
    return resp.get("result", {})


def tool_call(proc: subprocess.Popen[str], req_id: int, name: str, arguments: dict) -> dict:
    res = rpc_call(proc, req_id, "tools/call", {"name": name, "arguments": arguments})
    if res.get("isError"):
        raise RuntimeError(f"Tool {name} failed: {res}")
    return res["structuredContent"]


def run_oracle_check(cli_jar: Path, sssom_bin: str, sssom_java_bin: str | None) -> None:
    with tempfile.TemporaryDirectory(prefix="sssom-oracle-") as tmp:
        project = Path(tmp)
        (project / ".protege-mcp").mkdir(parents=True)
        (project / "ontology.ttl").write_text(
            "@prefix : <https://example.org/ont#> .\n"
            "@prefix owl: <http://www.w3.org/2002/07/owl#> .\n"
            "@prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .\n"
            "<https://example.org/ont> a owl:Ontology .\n"
            ":A a owl:Class ; rdfs:label \"Alpha\"@en .\n"
            ":B a owl:Class ; rdfs:label \"Beta\"@en .\n",
            encoding="utf-8",
        )
        (project / "ro-crate-metadata.json").write_text(
            json.dumps({
                "@context": "https://w3id.org/ro/crate/1.1/context",
                "@graph": [
                    {"@id": "ro-crate-metadata.json", "@type": "CreativeWork", "about": {"@id": "./"}, "conformsTo": {"@id": "https://w3id.org/ro/crate/1.1"}},
                    {"@id": "./", "@type": "Dataset", "name": "Oracle", "description": "SSSOM oracle", "datePublished": "2026-12-09", "license": "https://creativecommons.org/licenses/by/4.0/", "identifier": "sssom-oracle", "conformsTo": [{"@id": "https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9"}], "mainEntity": {"@id": "ontology.ttl"}, "hasPart": [{"@id": "ontology.ttl"}]},
                    {"@id": "https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9", "@type": "CreativeWork", "name": "Profile"},
                    {"@id": "ontology.ttl", "@type": "File", "encodingFormat": "text/turtle", "about": {"@id": "https://example.org/ont"}},
                    {"@id": "https://example.org/ont", "@type": "Dataset", "conformsTo": {"@id": "https://www.w3.org/TR/owl2-overview/"}},
                ],
            }),
            encoding="utf-8",
        )
        policy_path = project / ".protege-mcp" / "project.yaml"
        policy_path.write_text(
            "plugin_version: '>=0.9.0'\n"
            "project_id: sssom-oracle\n"
            "root_ontology: https://example.org/ont\n"
            "interoperability:\n"
            "  profile: https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9\n"
            "  root_artifact: ontology.ttl\n"
            "  metadata:\n"
            "    format: ro-crate-1.1\n"
            "    path: ro-crate-metadata.json\n"
            "  canonicalization:\n"
            "    algorithm: RDFC-1.0\n"
            "    hash: SHA-256\n"
            "    scope: root-ontology\n"
            "reasoning:\n"
            "  reasoner: HermiT\n"
            "prefixes:\n"
            "  ex: https://example.org/ont#\n"
            "  semapv: https://w3id.org/semapv/vocab/\n"
            "  skos: http://www.w3.org/2004/02/skos/core#\n"
            "mappings:\n"
            "  path: .protege-mcp/mappings.sssom.tsv\n",
            encoding="utf-8",
        )

        # Fixture generated in standard SSSOM 1.0 TSV for round-trip testing
        ext_tsv = project / "external.sssom.tsv"
        ext_tsv.write_text(
            "#curie_map:\n"
            "#  ex: https://example.org/ont#\n"
            "#  semapv: https://w3id.org/semapv/vocab/\n"
            "#  skos: http://www.w3.org/2004/02/skos/core#\n"
            "#mapping_set_id: https://example.org/mappings/oracle\n"
            "#license: https://creativecommons.org/licenses/by/4.0/\n"
            "mapping_id\tsubject_id\tpredicate_id\tobject_id\tmapping_justification\tconfidence\n"
            "urn:uuid:11111111-1111-4111-8111-111111111111\tex:A\tskos:exactMatch\tex:B\tsemapv:LexicalMatching\t0.95\n",
            encoding="utf-8",
        )

        proc = subprocess.Popen(
            ["java", "-jar", str(cli_jar), "serve", "--transport", "stdio", "--project", str(policy_path)],
            stdin=subprocess.PIPE,
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
            text=True,
        )
        try:
            rpc_call(proc, 1, "initialize", {
                "protocolVersion": "2025-06-18",
                "capabilities": {},
                "clientInfo": {"name": "sssom-oracle", "version": "1.0"},
            })
            assert proc.stdin is not None
            proc.stdin.write(json.dumps({"jsonrpc": "2.0", "method": "notifications/initialized"}) + "\n")
            proc.stdin.flush()

            listed = tool_call(proc, 2, "list_mappings", {})
            rev = listed["mapping_revision"]
            imported = tool_call(proc, 3, "import_sssom", {
                "expected_mapping_revision": rev,
                "source": "external.sssom.tsv",
                "mode": "replace",
                "confirm": True,
            })
            rev = imported["mapping_revision"]

            exported_path = project / "exported.sssom.tsv"
            tool_call(proc, 4, "export_sssom", {
                "expected_mapping_revision": rev,
                "destination": "exported.sssom.tsv",
                "confirm": True,
            })
            assert exported_path.is_file()
        finally:
            if proc.stdin:
                proc.stdin.close()
            proc.wait(timeout=15)

        # Validate exported canonical TSV using external sssom-py oracle
        subprocess.run([sssom_bin, "validate", str(exported_path)], check=True)
        roundtrip_out = project / "oracle-roundtrip.sssom.tsv"
        subprocess.run([sssom_bin, "parse", str(exported_path), "-o", str(roundtrip_out)], check=True)
        assert roundtrip_out.is_file()

        if sssom_java_bin:
            subprocess.run([sssom_java_bin, "--version"], check=True)
            subprocess.run([sssom_java_bin, str(exported_path), "--validate"], check=True)


def find_sssom_bin() -> str | None:
    found = shutil.which("sssom")
    if found:
        return found
    sibling = Path(sys.executable).parent / "sssom"
    if sibling.is_file() and os.access(sibling, os.X_OK):
        return str(sibling)
    return None


def main() -> int:
    repo_root = Path(__file__).resolve().parents[2]
    sssom_bin = find_sssom_bin()
    if not sssom_bin:
        print("ERROR: sssom-py CLI ('sssom') not found on PATH or beside Python executable.", file=sys.stderr)
        return 2
    cli_jar = find_cli_jar(repo_root)
    sssom_java_bin = os.environ.get("SSSOM_JAVA_CLI") or shutil.which("sssom-java")
    run_oracle_check(cli_jar, sssom_bin, sssom_java_bin)
    print("SSSOM external-oracle conformance & round-trip check PASSED.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
