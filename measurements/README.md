# Measurements

What a mutation run costs, measured on generated applications.

## The application

`ScaleAppGenerator.java` writes a Quarkus application with one resource, one service and one test class per domain.
Every resource has five annotations that are mutated (`@RolesAllowed` twice, `@Transactional`, `@NotBlank` twice) and
every test class has nine tests. Two of the five annotations are only tested on the happy path, so the expected
result is three mutants killed and two survived per domain. That gives a known answer to check a run against.

## Figures

Time of the whole `mvn test`, on an application that was already compiled:

| Application | Tests | Mutants | Without mutants | With mutants | Executions of tests with mutants |
|---|---|---|---|---|---|
| 40 domains | 360 | 200 | 12 s, 14 s | 22 s, 24 s, 24 s | 2520 |
| 200 domains | 1800 | 1000 | 23 s | 51 s, 52 s | 12600 |

Every run reported the expected result: 120 killed and 80 survived on 40 domains, 600 killed and 400 survived on 200
domains, nothing undecided and nothing left out. The mutants added 8 to 12 seconds on 40 domains and 28 to 29 seconds
on 200 domains, which is 30 to 60 milliseconds per mutant.

The prototype measured about 60 milliseconds per mutant for the same switch at run time, with only the two
`@RolesAllowed` mutants of every domain (80 mutants added 4.9 seconds on 40 domains). A run now takes longer in
proportion to a run without mutants because it tries all five mutants of a domain, and because every test class
runs once more without a mutant, after its mutants, to find the tests that cannot run twice.

Measured on 2026-12-17 on one desktop machine (Ryzen 5 5600GT, 12 threads, JDK 21, Maven 3.10.0, Quarkus 4.0.2)
that was busy with other work, with a load average near 6. Every figure is one run, so take them as orders of
magnitude. The application has no database, no Dev Services and no test resources.

## How to repeat

From the root of the repository:

```
mvn install -DskipTests
java measurements/ScaleAppGenerator.java /tmp/scale-app 40
mvn test-compile -f /tmp/scale-app
mvn test -f /tmp/scale-app
mvn test -f /tmp/scale-app -Dquarkus.mutation-testing.enabled=true
```

The `Scale run` workflow does the same on a GitHub Actions runner when it is started by hand, and fails when the
result is not the expected one.

## The prototype

[prototype.md](prototype.md) is the record of the script the idea was first tried with: mutants as changed class
files in dev mode, one Maven run per mutant, the first switch at run time, one real application and PIT on the same
application.
