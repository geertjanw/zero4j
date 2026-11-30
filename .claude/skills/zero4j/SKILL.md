---
name: zero4j
description: Audit a machine or fleet for Oracle JDKs that need a paid licence, and swap them for free OpenJDK builds with Zero4J. Use when someone asks about Oracle Java licensing, an Oracle audit, which Java installs they have, or moving off Oracle JDK.
---

# Zero4J: find paid Oracle JDKs and swap them

Zero4J is a single-JAR CLI in this repository. `scan` finds Java installations and labels each against Oracle's published licence terms. `swap` installs a free OpenJDK build of the same version next to an Oracle JDK, through the foojay Disco API.

## 1. Build it, once

```bash
mvn -q package            # produces target/zero4j.jar (Java 17+)
```

If Maven isn't available: `mkdir -p target/classes && javac --release 17 -d target/classes $(find src/main/java -name '*.java') && printf 'Main-Class: zero4j.Main\n' > target/MANIFEST.MF && jar cfm target/zero4j.jar target/MANIFEST.MF -C target/classes .`

## 2. Scan

Always scan with `--json` and read the result yourself, rather than parsing the table:

```bash
java -jar target/zero4j.jar scan --json                      # this machine's usual locations
java -jar target/zero4j.jar scan /path/one /path/two --json  # specific places, e.g. an unpacked image
java -jar target/zero4j.jar scan /srv --depth 5 --json       # deeper
```

Each line is one install: `home`, `vendor`, `version`, `feature`, `jre`, `oracleJdk`, `licence`, `explanation`, `note`.

`scan` runs `bin/java -XshowSettings:properties -version` on Oracle-built homes to tell Oracle JDK from Oracle's OpenJDK build. If the user doesn't want binaries executed, add `--no-exec`; those homes then come back as CHECK.

## 3. Report

Lead with the answer: how many installs need a paid licence, and where. Then group by verdict, most urgent first:

| licence | Tell the user |
|---|---|
| PAID | Oracle JDK under the OTN licence: free only for personal and development use. Commercial production use needs a Java SE subscription, which Oracle prices per employee. Swap first. |
| STALE | Still under a free licence, but free updates have ended, so the next security fix is paid. Swap before the next patch is needed. |
| FREE | Oracle JDK under NFTC, free for now. Mention the `note` (e.g. "free updates end September 2028"). |
| OPEN | An OpenJDK build. Nothing to do. |
| CHECK | Its own terms (Oracle GraalVM, IBM SDK, or unclassified with `--no-exec`). Say what it is and that its licence needs a human look. |

Always add one line: this is not legal advice, and the user's agreement with Oracle decides.

For a fleet, collect `scan --json` from each host into one file and summarise with DuckDB: `duckdb -c "SELECT host, licence, count(*) FROM 'fleet.ndjson' GROUP BY ALL ORDER BY ALL"`.

## 4. Swap, only when asked

Never swap without the user asking for it. Show the dry run first and wait for a yes:

```bash
java -jar target/zero4j.jar swap "<home from the scan>" --dry-run
java -jar target/zero4j.jar swap "<home from the scan>"                  # default: Eclipse Temurin
java -jar target/zero4j.jar swap "<home from the scan>" --to corretto    # or zulu, microsoft, liberica, sap_machine
```

`swap` downloads the same feature release for the same platform and package type (JDK or JRE), verifies the checksum and unpacks it into `~/.zero4j/jdks`. It never deletes or changes the original.

After a swap, tell the user the new home and the two steps left to them: point `JAVA_HOME` and `PATH` at it and test, then remove the old Oracle JDK themselves. Do not delete it for them unless they explicitly ask, and then only that one path.

## When it fails

- `cannot reach the Disco API`: the network blocks api.foojay.io. Say so; don't retry other ways.
- `No temurin jdk 8 for ...`: try another `--to` distribution, which may cover that platform.
- `Checksum mismatch`: the download was deleted. Don't retry with checks off; report it.
