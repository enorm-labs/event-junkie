#!/usr/bin/env python3
"""Asserts what stale-suppressions.py strips, which lines it gives each annotation, and how it matches
detekt's SARIF and the compiler's warnings back to each rule name (#6350).

Usage:
    python3 scripts/test_stale_suppressions.py

A plain script, not pytest: it counts its checks and exits non-zero when one fails.
validate-python.yml runs it. Fixture SARIF and compiler output only: no git, no Gradle, no network.
"""

import argparse
import importlib.util
import pathlib
import sys

HERE = pathlib.Path(__file__).resolve().parent

SERVICE = """package de.norm.events

/** A service. The KDoc says `@Suppress("LongComment")` in passing. */
@Service
@Suppress(
    "LongParameterList", // one per collaborator
    "TooManyFunctions" // "quoted" (paren
)
class EventService(
    private val a: A,
    private val b: B,
) {
    @Suppress("UNCHECKED_CAST") // the cache stores Any
    fun <V> get(key: String): V? = cache[key] as V?

    @Suppress("TooGenericExceptionCaught") fun load() {
        try {
            fetch()
        } catch (e: Exception) {
            log(e)
        }
    }

    @Suppress("UNUSED_PARAMETER", "unused")
    private fun handler(request: Request) = Unit

    @Suppress("DEPRECATION", "SOME_NEW_WARNING", "NotADetektRule")
    fun old() = legacy()

    @GetMapping
    @Suppress("LongParameterList") // one per filter
    @Operation(
        summary = "List"
    )
    suspend fun findAll(
        @Suppress("UNUSED_PARAMETER") venueId: Long?,
        date: LocalDate?,
    ): List<Event> = emptyList()
}
"""

RULE_TEST = '''@file:Suppress("TooManyFunctions")

class LongCommentTest {
    val code =
        """
        @Suppress("LongComment")
        fun a() = "${'$'}{x}"
        """
    val other = "@Suppress(\\"LongComment\\")"
    val quote = '"'
}
'''


def load():
    # The hyphen in the file name rules out a plain import.
    spec = importlib.util.spec_from_file_location("stale_suppressions", HERE / "stale-suppressions.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def sarif(results, rules):
    return {
        "runs": [
            {
                "tool": {"driver": {"rules": [{"id": rule} for rule in rules]}},
                "results": [
                    {
                        "ruleId": rule,
                        "locations": [
                            {"physicalLocation": {"artifactLocation": {"uri": uri}, "region": {"startLine": line}}}
                        ],
                    }
                    for rule, uri, line in results
                ],
            }
        ]
    }


RULES = [
    "detekt.complexity.LongParameterList",
    "detekt.complexity.TooManyFunctions",
    "detekt.exceptions.TooGenericExceptionCaught",
    "detekt.style.UnusedParameter",
    "detekt.style.UnusedPrivateFunction",
    "detekt.potential-bugs.UnsafeCast",
    "detekt.potential-bugs.Deprecation",
]


def main():
    argparse.ArgumentParser(description=__doc__.splitlines()[0]).parse_args()
    module = load()
    checks = []
    path = "events-bff/src/main/kotlin/de/norm/events/EventService.kt"

    stripped, notes = module.strip(path, SERVICE)
    lines = stripped.split("\n")
    checks.append(("stripping keeps every line number", stripped.count("\n") == SERVICE.count("\n")))
    checks.append(("no annotation is left", "@Suppress(" not in module.lex(stripped)[0]))
    checks.append(("a suppression in a KDoc stays", '`@Suppress("LongComment")`' in stripped))
    checks.append(("the comment after an annotation stays", lines[12].strip() == "// the cache stores Any"))
    checks.append(("code after an annotation on its line stays", lines[15].strip() == "fun load() {"))
    checks.append(("an annotation-only line becomes empty", lines[4] == "" and lines[23] == ""))
    checks.append(("seven annotations", len(notes) == 7))
    by_line = {note["line"]: note for note in notes}
    checks.append(
        (
            "a multi-line annotation reads each name on its own line, past comments with quotes and parens",
            by_line[5]["names"] == [("LongParameterList", 6), ("TooManyFunctions", 7)],
        )
    )
    checks.append(("a class runs from its KDoc to its closing brace", by_line[5]["range"] == (3, 39)))
    checks.append(("an expression body is its own two lines", by_line[13]["range"] == (13, 14)))
    checks.append(("a function on the annotation's line runs to its brace", by_line[16]["range"] == (16, 22)))
    checks.append(("a member stops before the next one", by_line[27]["range"] == (27, 28)))
    checks.append(("a multi-line annotation below does not end the declaration", by_line[31]["range"] == (30, 38)))
    checks.append(("a parameter's annotation covers its line", by_line[36]["range"] == (36, 36)))

    rule_test = "detekt-rules/src/test/kotlin/LongCommentTest.kt"
    stripped_rule, rule_notes = module.strip(rule_test, RULE_TEST)
    checks.append(
        (
            "a suppression in a string literal is not an annotation",
            len(rule_notes) == 1 and stripped_rule.count('@Suppress(\\"LongComment\\")') == 1,
        )
    )
    checks.append(("nor one in a raw string", '        @Suppress("LongComment")' in stripped_rule))
    checks.append(("a file annotation covers the file", rule_notes[0]["range"] == (1, RULE_TEST.count("\n") + 1)))

    root = pathlib.Path("/tmp/copy")
    document = sarif(
        [
            ("detekt.complexity.LongParameterList", f"file:///tmp/copy/{path}", 9),
            ("detekt.exceptions.TooGenericExceptionCaught", f"file:///tmp/copy/{path}", 19),
            ("detekt.style.UnusedPrivateFunction", f"file:///tmp/copy/{path}", 25),
            ("detekt.complexity.LongParameterList", f"file:///tmp/copy/{path}", 35),
            ("detekt.complexity.LongParameterList", f"file:///tmp/copy/{path}", 60),
            ("detekt.complexity.TooManyFunctions", "events-bff/src/main/kotlin/Other.kt", 1),
        ],
        RULES,
    )
    findings, known = module.parse_sarif(document, root)
    checks.append(("a SARIF file URI is relative to the copy", findings[0] == (path, 9, RULES[0])))
    checks.append(("a relative SARIF URI stays", findings[-1][0] == "events-bff/src/main/kotlin/Other.kt"))
    checks.append(("the run's rules are the detekt vocabulary", known == set(RULES)))

    output = "\n".join(
        [
            "> Task :events-bff:compileKotlin",
            f"w: file:///tmp/copy/{path}:14:36 Unchecked cast of 'Any?' to 'V?'.",
            f"w: file:///tmp/copy/{path}:28:15 'fun legacy(): Unit' is deprecated. Use modern.",
            f"w: file:///tmp/copy/{path}:28:15 Something the table does not know.",
            "w: -Xjsr305 is a deprecated option",
        ]
    )
    warnings, unmapped = module.parse_warnings(output, root)
    checks.append(("a warning maps to its name", (path, 14, "UNCHECKED_CAST") in warnings))
    checks.append(("a deprecation maps to DEPRECATION", (path, 28, "DEPRECATION") in warnings))
    checks.append(("an unknown text is unmapped", unmapped == [(path, 28, "Something the table does not know.")]))

    verdicts = {(line, name): verdict for verdict, _, line, name in module.classify(notes, findings, warnings, known)}
    checks.append(("a detekt finding in range is load-bearing", verdicts[(6, "LongParameterList")] == "LOAD-BEARING"))
    checks.append(("a rule whose finding is in another file is stale", verdicts[(7, "TooManyFunctions")] == "STALE"))
    checks.append(("a compiler warning in range is load-bearing", verdicts[(13, "UNCHECKED_CAST")] == "LOAD-BEARING"))
    checks.append(("a finding past an annotation below matches", verdicts[(31, "LongParameterList")] == "LOAD-BEARING"))
    checks.append(("a same-line declaration matches", verdicts[(16, "TooGenericExceptionCaught")] == "LOAD-BEARING"))
    checks.append(("`unused` is held by UnusedPrivateFunction", verdicts[(24, "unused")] == "LOAD-BEARING"))
    checks.append(
        ("UNUSED_PARAMETER with no UnusedParameter finding is stale", verdicts[(24, "UNUSED_PARAMETER")] == "STALE")
    )
    checks.append(("a mapped compiler name that fires holds", verdicts[(27, "DEPRECATION")] == "LOAD-BEARING"))
    checks.append(("an unmapped compiler name is UNKNOWN, not stale", verdicts[(27, "SOME_NEW_WARNING")] == "UNKNOWN"))
    checks.append(("a name nobody knows is UNKNOWN", verdicts[(27, "NotADetektRule")] == "UNKNOWN"))

    alias_findings = [(path, 25, "detekt.style.UnusedParameter")]
    alias = {(line, name): v for v, _, line, name in module.classify(notes, alias_findings, [], known)}
    checks.append(("UNUSED_PARAMETER is held by UnusedParameter", alias[(24, "UNUSED_PARAMETER")] == "LOAD-BEARING"))
    checks.append(("UNCHECKED_CAST with no warning is stale", alias[(13, "UNCHECKED_CAST")] == "STALE"))

    forms = module.detekt_matcher
    checks.append(("detekt: prefix", forms("detekt:LongParameterList", known)(RULES[0])))
    checks.append(("rule-set form", forms("complexity:LongParameterList", known)(RULES[0])))
    checks.append(("a rule set suppresses its rules", forms("complexity", known)(RULES[1])))
    checks.append(("but not another set's", not forms("complexity", known)(RULES[2])))

    summary = module.summary(notes, module.classify(notes, findings, warnings, known), unmapped)
    checks.append(("the summary counts", summary.startswith("7 annotations in 1 files, 11 (annotation, rule) pairs")))

    failed = [name for name, ok in checks if not ok]
    for name in failed:
        print(f"FAIL {name}")
    print(f"{len(checks) - len(failed)} of {len(checks)} checks passed")
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
