# Zero4J

**Zero Oracle licence fees, zero audit surprises.**

Zero4J finds every Java installation on a machine, tells Oracle JDK apart from the free OpenJDK builds, flags the ones that need a paid Oracle licence, and swaps them for a free OpenJDK build of the same version.

```
$ java -jar zero4j.jar scan
       VERSION                VENDOR                   LOCATION
PAID   17.0.15                Oracle JDK               /Library/Java/JavaVirtualMachines/jdk-17.jdk/Contents/Home
PAID   1.8.0_391 (JRE)        Oracle JDK               /Library/Internet Plug-Ins/JavaAppletPlugin.plugin/Contents/Home
STALE  21.0.12                Oracle JDK               /Library/Java/JavaVirtualMachines/jdk-21.jdk/Contents/Home
FREE   25.0.1                 Oracle JDK               /Library/Java/JavaVirtualMachines/jdk-25.jdk/Contents/Home
OPEN   21.0.13.1              Eclipse Adoptium         /Users/you/.sdkman/candidates/java/21.0.13.1-tem

5 installs: 2 need a paid Oracle licence, 1 have no more free updates, 0 to check.

Swap one for a free OpenJDK build of the same version:
  zero4j swap "/Library/Java/JavaVirtualMachines/jdk-17.jdk/Contents/Home"
```

One JAR, no dependencies, runs on Java 17+ on macOS, Linux and Windows.

## Why

Most Java licence trouble isn't a decision anyone made. It's an Oracle JDK someone installed years ago, a JRE that came with a tool, or an update that quietly moved from a free licence to a paid one. Since 2023, Oracle prices its Java SE subscription per employee, not per machine. One forgotten install can make the whole company count.

Every OpenJDK distribution is built from the same source. For almost every application, swapping an Oracle JDK for Temurin, Corretto or another free build of the same version changes nothing except the bill.

## The verdicts

| Verdict | Meaning |
|---|---|
| **PAID** | Oracle JDK under the OTN licence: free for personal and development use, a paid subscription for commercial production use |
| **STALE** | Oracle JDK still under a free licence, but its free updates have ended: every security fix from here comes under a paid licence |
| **FREE** | Oracle JDK under the No-Fee Terms and Conditions (NFTC): free for all use, for now |
| **OPEN** | An OpenJDK build (GPLv2 with Classpath Exception), from any vendor, Oracle's own jdk.java.net builds included |
| **CHECK** | A commercial build with its own terms, such as Oracle GraalVM or IBM's SDK |

The rules follow Oracle's [Java SE Licensing FAQ](https://www.oracle.com/java/technologies/javase/jdk-faqs.html) and [Support Roadmap](https://www.oracle.com/java/technologies/java-se-support-roadmap.html) as of November 2026:

| Oracle JDK | Licence |
|---|---|
| 8u202 and earlier | Binary Code Licence: free, but no updates since January 2019 (STALE) |
| 8u211 and later, 11, 12–16 | OTN (PAID) |
| 17.0.0–17.0.12 | NFTC, free updates ended September 2024 (STALE) |
| 17.0.13 and later | OTN (PAID) |
| 21.0.0–21.0.12 | NFTC, free updates ended September 2026 (STALE) |
| 21.0.13 and later | OTN (PAID) |
| 25 | NFTC, free updates until September 2028 (FREE) |
| 18–20, 22–24, 26, 27 | NFTC for their whole six-month life (FREE) |

**Zero4J is not legal advice.** It tells you where to look; your licence agreement with Oracle decides the rest.

## How it tells them apart

The vendor alone isn't enough: Oracle ships both Oracle JDK (commercial terms) and its own OpenJDK builds at jdk.java.net (GPL), and both say `IMPLEMENTOR="Oracle Corporation"`. Zero4J reads each installation's `release` file and, only for Oracle-built homes, asks the binary itself with `java -XshowSettings:properties -version`. Oracle JDK reports `Java(TM) SE Runtime Environment`; an OpenJDK build reports `OpenJDK Runtime Environment`. Use `--no-exec` if you'd rather it never runs a binary; Oracle-built homes it can't classify are then marked CHECK.

It looks in the usual places on each platform: `/Library/Java/JavaVirtualMachines`, the old Java browser plug-in, `/usr/lib/jvm`, `/opt`, `C:\Program Files\Java`, SDKMAN!, IntelliJ's `~/.jdks`, Gradle toolchains, asdf and mise, plus `JAVA_HOME` and the `java` on your `PATH`. Pass paths to scan anything else, such as an unpacked container image.

## Usage

```bash
mvn package

# This machine
java -jar target/zero4j.jar scan

# Somewhere specific, deeper
java -jar target/zero4j.jar scan /srv /opt/apps --depth 5

# A fleet: one JSON line per install, with the host name, ready for DuckDB or jq
java -jar zero4j.jar scan --json >> fleet.ndjson
duckdb -c "SELECT licence, count(*) FROM 'fleet.ndjson' GROUP BY ALL"

# CI or a login script: fail when a paid Oracle JDK is present
java -jar zero4j.jar scan --fail-on-paid
```

### Swapping

```bash
java -jar zero4j.jar swap "/Library/Java/JavaVirtualMachines/jdk-17.jdk/Contents/Home" --dry-run
java -jar zero4j.jar swap "/Library/Java/JavaVirtualMachines/jdk-17.jdk/Contents/Home"
java -jar zero4j.jar swap /usr/java/jre1.8.0_391 --to corretto
```

`swap` looks up the latest free build of the same feature release, for the same platform and the same package type (JDK or JRE), through the [Foojay Disco API](https://api.foojay.io/swagger-ui). It downloads it, verifies its published checksum and unpacks it into `~/.zero4j/jdks`. Pick any distribution the Disco API knows with `--to`; the default is Eclipse Temurin.

It never touches the original installation. Point `JAVA_HOME` at the new home, test your applications on it, then remove the Oracle JDK yourself.

## Claude Code skill

The repository includes a [Claude Code skill](.claude/skills/zero4j/SKILL.md). Open the repo in Claude Code and ask "which of my Java installs need an Oracle licence?": Claude builds Zero4J, scans, reports by verdict, and only swaps when you ask. To use it outside this repo, copy `.claude/skills/zero4j/` into `~/.claude/skills/`.

## License

Apache License 2.0
