# todo-api - Java

A plain Java 17 application: the HTTP server that ships with the JDK plus JDBC. Its only
third-party library is the PostgreSQL JDBC driver. What it does and how it is configured
is described in [`docs/api.md`](../docs/api.md).

|                 |                                                                    |
|-----------------|--------------------------------------------------------------------|
| Build needs     | a JDK, version 17 or newer, and Maven 3.6.3 or newer               |
| Build command   | `mvn -B package`, which produces `target/todo-api.jar`             |
| Runtime         | Java 17 or newer; a headless JRE is enough (tested with 17 and 21) |
| Start command   | `java -jar todo-api.jar`                                           |
| Listens on      | `0.0.0.0:$APP_PORT` (default 8080)                                 |
| Health probe    | `java -jar todo-api.jar --healthcheck`                             |

## Files

```text
pom.xml              build definition: Java level, dependency, plugins
src/main/java/       the application sources
```

## Build and run it without Docker

```sh
mvn -B package
export DB_HOST=localhost DB_NAME=todos DB_USER=todo DB_PASSWORD=change-me
java -jar target/todo-api.jar
```

## Good to know

- `target/todo-api.jar` is a self-contained "fat jar": the application classes and the JDBC
  driver in one file. It is the only file the service needs at run time, next to a Java
  runtime.
- Maven downloads its plugins and the driver from Maven Central on the first build and
  keeps them in `~/.m2/repository`. What gets downloaded depends on `pom.xml` only, not on
  the sources.
- Building needs a JDK (it contains the compiler, `javac`); a JRE can only run programs.
  `mvn -version` shows which Java installation Maven is using. If that is older than 17,
  the build stops with `release version 17 not supported`.
- The JVM sizes its heap from the memory it is allowed to use and respects container
  memory limits. Extra JVM options can be passed in the `JAVA_TOOL_OPTIONS` environment
  variable, for example `-XX:MaxRAMPercentage=75`.
- On `SIGTERM` the service logs `shutting down` and stops. The JVM then exits with status
  143 (128 + 15). That is normal for a Java program and not a crash.
- `jdeps --print-module-deps --ignore-missing-deps --multi-release 17 target/todo-api.jar`
  lists the JDK modules the jar refers to.
