# Docker lab: one API, three languages, one database

You are the DevOps engineer of a small team. The developers wrote the same small service
three times - in Python, in Java and in Go - and it works on their laptops. None of them
knows Docker.

Your job: package each service as a container image **based on Rocky Linux**, keep the
images **small**, and run all three next to a **PostgreSQL 17** database with **Docker
Compose**.

This repository contains application code only. There is no Dockerfile, no Compose file
and no Makefile in it. You write them.

## What you get

```text
python/     the service in Python (Flask, gunicorn)      -> python/README.md
java/       the service in Java 17 (Maven)               -> java/README.md
go/         the service in Go                            -> go/README.md
db/init.sql the table all three services use, plus three seed rows
docs/api.md endpoints, environment variables, start-up behaviour
scripts/smoke-test.sh   checks a running service from the outside
```

Each language directory has a short README that tells you how the developers build and
start the service. Read it before you write the Dockerfile for that language.

## The application in one minute

A to-do list API. The three implementations behave the same; the full contract is in
[`docs/api.md`](docs/api.md).

| Method and path            | What it does            |
|----------------------------|-------------------------|
| `GET /`                    | language and version    |
| `GET /healthz`             | 200 if the database answers, 503 if not |
| `GET /api/todos`           | list                    |
| `POST /api/todos`          | create                  |
| `GET /api/todos/{id}`      | read                    |
| `PUT /api/todos/{id}`      | update                  |
| `DELETE /api/todos/{id}`   | delete                  |

What matters for you:

- It listens on port **8080** (`APP_PORT`) and is configured **only through environment
  variables**: `DB_HOST`, `DB_PORT`, `DB_NAME`, `DB_USER`, `DB_PASSWORD`, `APP_VERSION`.
- It **needs the database at start-up**. If the database is not reachable, or the table
  `todos` does not exist, the service prints `fatal: ...` and exits with status 1. It does
  not wait and it does not retry.
- It **does not create the table**. `db/init.sql` has to be loaded into the database.
- It logs to stdout, writes nothing to disk and stops cleanly on `SIGTERM`.
- It can check its own health, so your images do not need `curl`.

## Where you are going

```text
        your machine
   :8081        :8082        :8083
     |            |            |
+----------+ +----------+ +----------+
|  python  | |   java   | |    go    |     three images you build,
|  :8080   | |  :8080   | |  :8080   |     based on Rocky Linux
+----+-----+ +----+-----+ +----+-----+
     |            |            |           one Compose network
     +------------+------------+
                  |
           +------+------+
           | postgres:17 |---- named volume (data)
           |    :5432    |---- db/init.sql (schema)
           +-------------+
```

All three services share one database, so a todo created through the Python service shows
up in the Go and Java services as well.

## Ground rules

1. **Do not change existing files.** You only add new ones.
2. **Rocky Linux only.** Every `FROM` in your Dockerfiles names an image from the
   [`rockylinux/rockylinux`](https://hub.docker.com/r/rockylinux/rockylinux) repository
   on Docker Hub (Rocky Linux 9 or 10, any variant) or an earlier stage of the same
   Dockerfile. No `python:`, `golang:`, `maven:` or `eclipse-temurin:` images, no Alpine,
   Debian or distroless, no `scratch`.
3. **The database is the official `postgres:17` image, unchanged.** You configure it; you
   do not build your own database image.
4. **No `latest`.** Every image reference carries an explicit version tag.
5. **No secrets** in an image, in `compose.yaml` or in git.
6. **No root.** The process in each of your three app containers runs as an unprivileged user.

> Use `rockylinux/rockylinux`, not the Docker Official Image called just `rockylinux`.
> That one has not been updated for about two years and has no Rocky Linux 10.

## Before you start

You need Docker with BuildKit and Compose v2 (`docker compose version`), `git`, `bash` and
`curl`. `make` is needed only for the optional part.

Keep a file called `REPORT.md` open from the first minute. Several steps ask you to paste
a command, its output, or a short explanation into it.

---

## Part 1 - Meet the database, with plain `docker` commands

No Compose yet. Do by hand what Compose will do for you later.

1. Create a user-defined bridge network and a named volume.
2. Start a `postgres:17` container on that network. Give it a database, a user and a
   password, store its data in the named volume, and make the image load `db/init.sql`
   by itself on first start. The [image documentation](https://hub.docker.com/_/postgres)
   explains how. Do not publish a port.
3. Use `docker exec` and `psql` to show that the table `todos` exists and has three rows.
   Insert a fourth row.
4. Remove the container, start a new one with the same volume, and count the rows. Then
   remove the container **and** the volume, start again, and count once more.

In `REPORT.md`: the commands you used, and two sentences on what step 4 showed you about
the data and about the init script.

## Part 2 - Three Dockerfiles

Write `python/Dockerfile`, `java/Dockerfile` and `go/Dockerfile`, each with a
`.dockerignore` next to it. The build context of each image is its language directory,
for example `docker build -t todo-api-go:1.0.0 go/`.

Every image must meet these points:

| #  | Requirement |
|----|-------------|
| 1  | **Multi-stage.** The final stage holds only what the service needs to run: no compiler, no build tool (`gcc`, Maven, `javac`, the Go toolchain), no package-manager cache, and nothing from this repository that the service does not use. |
| 2  | The container starts the service the way the language README describes, and the service answers on port 8080. `EXPOSE` documents the port. |
| 3  | **Not root:** a dedicated user with a fixed numeric UID. The application files are not writable by that user. |
| 4  | **The service is PID 1** (exec form). `docker stop` returns in under 3 seconds, and the exit code of the container is not 137. |
| 5  | A **`HEALTHCHECK`** that uses the health probe built into the service. |
| 6  | A build argument **`APP_VERSION`**. Its value is what `GET /` reports as `version`, and it appears in an `org.opencontainers.image.version` label. |
| 7  | **Cache-friendly order.** After a change to a source file only, a rebuild does not download the dependencies again. |
| 8  | The **base image is pinned** to a specific tag, and packages are installed without documentation and without weak dependencies. |
| 9  | The `.dockerignore` keeps everything out of the build context that the build does not need. |
| 10 | Nothing in the Dockerfile is tied to one CPU architecture: it builds on an x86-64 machine and on an ARM64 machine (for example an Apple Silicon Mac). |

When an image is ready, run it **by hand** on the network from Part 1, connected to your
Part 1 database, with a published port. Then check it:

```sh
scripts/smoke-test.sh http://localhost:8081
```

In `REPORT.md`: for each language, the `docker run` command you used, and the build output
that proves requirement 7.

## Part 3 - Put the images on a diet

1. **Baseline.** For each language, write the simplest Dockerfile that works: one stage,
   `FROM rockylinux/rockylinux:9`, install the toolchain, copy everything, build, run.
   Keep these files as `Dockerfile.naive` and note the image sizes. This is the "before".
2. **Result.** Measure your real images from Part 2 and improve them until you run out of
   ideas. Look at where the megabytes are with `docker image history`.
3. **Explain.** For each language, name the changes that saved the most space.

In `REPORT.md`: a table with the baseline size, the final size and the saving in percent
for each language, followed by your explanation. Take all measurements on the same machine
with the same command, because Docker reports sizes differently depending on how it stores
images.

For orientation:

- The application itself is tiny: the Go executable is 7 to 10 MB depending on how it is
  built, the Python packages are about 20 MB, the Java jar is a little over 1 MB.
  Everything else in your image is the base image, a language runtime, or something left
  behind.
- The Rocky Linux variants differ a lot. Compressed sizes on Docker Hub in November 2026
  (x86-64): `9` is 66 MB, `9-minimal` 48 MB, `9-ubi-micro` 7 MB.
- A multi-stage build that ends on a `-minimal` image is the expected result. Ending on
  `-ubi-micro`, or shipping a cut-down Java runtime, is the advanced level (see the stretch
  goals).

## Part 4 - One Compose file

Write `compose.yaml` in the repository root. After `cp .env.example .env`, this single
command must bring up the whole stack from a fresh clone, and return only when every
container is healthy:

```sh
docker compose up --build --detach --wait
```

**Services.** Four of them, with these names: `db`, `python`, `java`, `go`.

**Database (`db`)**

- `postgres:17`; database name, user and password come from `.env`
- data in a named volume
- `db/init.sql` loaded by the image on first start, mounted read-only
- a health check that passes only when the server accepts connections
- not reachable from outside the Compose network: no published port

**Applications (`python`, `java`, `go`)**

- built from your Dockerfiles, with `APP_VERSION` passed as a build argument
- an `image:` name with a version tag, so that the built images can be pushed
- configuration through environment variables; credentials come from `.env`
- start only after `db` is **healthy**, not merely started
- published on host ports 8081 (python), 8082 (java) and 8083 (go)
- `restart: unless-stopped`
- a memory limit and a CPU limit

**Around them**

- a network that you declare yourself in the file; the services find the database by its
  service name
- `.env.example` with harmless example values is committed; `.env` is not (it is already
  in `.gitignore`)
- `docker compose config` prints your file without warnings

## Part 5 - Prove it

Run each check and paste the command and the relevant output into `REPORT.md`.

1. **It works.**
   `scripts/smoke-test.sh http://localhost:8081 http://localhost:8082 http://localhost:8083`
   ends with `All checks passed.`
2. **Data survives.** Create a todo. `docker compose down`, then `up` again: the todo is
   still there. `docker compose down --volumes`, then `up`: it is gone and the three seed
   rows are back. Explain both results.
3. **Start order.** Show that the three services started after `db` became healthy. Then
   remove the health condition for a moment, start from an empty volume, and describe
   what you see in `docker compose ps` and in the logs. Put the condition back.
4. **Failure and recovery.** Stop only `db`. What do `docker compose ps` and `/healthz`
   report for the services after a while? Start `db` again. Do they recover without a
   restart?
5. **Fast stop.** `time docker compose stop python java go` finishes in a second or two.
   It does not wait for the ten-second kill timeout.
6. **Not root.** Show the user each service runs as.
7. **Limits.** Show the memory limits with `docker stats --no-stream`.
8. **Logs.** Show the request lines of one service with `docker compose logs`.
9. **Inside the network.** Show with `docker network inspect` which containers are on your
   network, and that port 5432 is not published on the host.

## Part 6 - Share the images

1. Push your three images to a registry: your Docker Hub account, or a registry that you
   run yourself in a container from the official `registry` image.
2. Delete the three images from your machine. Bring the stack up again **without
   building**, so that Compose has to pull them.

In `REPORT.md`: the full image names, the commands, and one sentence that explains each
part of a name such as `localhost:5000/todo-api-go:1.0.0`.

## Part 7 (optional) - A Makefile

Write a `Makefile` in the repository root, so that nobody on the team has to remember the
Compose commands.

| Target         | What it does |
|----------------|--------------|
| `make build`   | builds the three images |
| `make up`      | starts the stack in the background and returns when everything is healthy |
| `make down`    | stops and removes the containers and the network; **the data stays** |
| `make destroy` | like `down`, and also removes the data volume and the images this project built |

After `make destroy`, `docker ps -a`, `docker volume ls` and `docker image ls` show nothing
that belongs to this project. Declare the targets as `.PHONY`. Good additions are `logs`,
`ps`, `test` (runs the smoke test), `push`, and a `help` target that runs when `make` is
called without arguments.

## Stretch goals (optional)

Pick what interests you. Each one is worth a paragraph in `REPORT.md`.

- **Micro.** End a Dockerfile on a `-ubi-micro` image. It has no package manager, so
  anything the service needs has to be put there from an earlier stage.
- **Custom Java runtime.** Build a runtime with `jlink` that contains only the JDK modules
  the service uses, and ship that instead of a full JRE.
- **Secrets.** Give the password to PostgreSQL and to the services as a Compose secret
  instead of an environment variable. The services read `DB_PASSWORD_FILE`; the postgres
  image has a matching variable.
- **Hardening.** Run the services with a read-only root filesystem, without Linux
  capabilities and with `no-new-privileges`.
- **Build cache.** Use BuildKit cache mounts so that even a change to `requirements.txt`,
  `pom.xml` or `go.mod` does not download everything again.
- **Two architectures.** Build one image for `linux/amd64` and `linux/arm64` with
  `docker buildx` and push it as a single tag.
- **Scan.** Scan a naive image and your final image with `docker scout` or Trivy and
  compare the number of findings.
- **`docker init`.** Run it on a copy of one language directory and compare the generated
  Dockerfile with yours. What did it do better, and why can you not use it as it is?
- **Swarm.** Deploy your Compose file as a stack on a single-node Swarm. Which settings
  does `docker stack deploy` ignore or reject?

---

## What you hand in

```text
python/Dockerfile   python/.dockerignore   python/Dockerfile.naive
java/Dockerfile     java/.dockerignore     java/Dockerfile.naive
go/Dockerfile       go/.dockerignore       go/Dockerfile.naive
compose.yaml
.env.example
REPORT.md
Makefile            (optional)
```

Work on a branch named `solution/<your-name>` and hand it in the way your instructor tells
you.

`REPORT.md` contains, in this order: the notes for Parts 1 to 6, the size table, and your
answers to the review questions below.

## How it is assessed

| Area | Weight |
|------|--------|
| The three images build, start and pass the smoke test; the ground rules are respected | 25 % |
| Dockerfile quality: the ten requirements of Part 2 | 20 % |
| Size: baseline, result and explanation (Part 3) | 15 % |
| The Compose stack (Part 4) | 20 % |
| Evidence and answers in `REPORT.md` (Parts 1, 5, 6 and the review questions) | 20 % |
| Makefile and stretch goals | bonus |

A reviewer will clone your branch, run `cp .env.example .env` and the command from Part 4,
and then the smoke test. Make sure that works on a machine that has never seen your
project.

## Review questions

Answer each one in two to five sentences, in your own words, using your own images and
containers as the example.

1. What is the difference between an image and a container? Which of your commands in
   this lab created images, and which created containers?
2. A container is "a process with isolation and limits". Which kernel feature provides
   the isolation, which provides the limits, and where did you use each in this lab?
3. `CMD` and `ENTRYPOINT`: what did you put in each, and why? What happens when you append
   an argument to `docker run <your-image>`?
4. What is the difference between the shell form and the exec form? Why did requirement 4
   in Part 2 force you to care?
5. `ARG` and `ENV`: which one exists at build time, which one in the running container?
   Why is neither a good place for a password?
6. Which line of your Dockerfile makes a rebuild slow when it changes, and which lines
   are almost free? Explain with the build cache.
7. What is the difference between `EXPOSE` in a Dockerfile and `ports:` in a Compose file?
   Why can the services reach the database although it publishes no port?
8. Why does `DB_HOST=localhost` not work inside a container? What do the services use
   instead, and who answers that name lookup?
9. Named volume, bind mount, container layer: where does each of the following live, and
   what happens to it on `docker compose down`? The database files, `db/init.sql`, a file
   that a process writes to `/tmp`.
10. You changed `db/init.sql` and ran `docker compose up` again, but the table did not
    change. Why, and what are your options?
11. Why should a container not run as root, even though it is isolated?
12. What does `depends_on` guarantee without a condition, and what does it guarantee with
    `condition: service_healthy`? Is a restart policy a replacement for it?

---

## Hints

Try first. Open a hint when you are stuck.

<details>
<summary>Looking inside the base images</summary>

Start a throw-away container and look around: `docker run --rm -it rockylinux/rockylinux:9 bash`.
`dnf search`, `dnf info` and `dnf repoquery --requires <package>` tell you which packages
exist, how big they are and what they pull in. The `-minimal` variant has `microdnf`
instead of `dnf`; the `-ubi-micro` variant has no package manager at all.

The same language can come in several packages and versions. Compare what the language
README asks for with what `dnf` offers, and check the result (`python3 --version`,
`java -version`, `mvn -version`, `go version`).
</details>

<details>
<summary>Smaller package installs</summary>

Look up these `dnf` options: `--nodocs`, `--setopt=install_weak_deps=False`. Clean the
package cache in the same `RUN` instruction that filled it: a file deleted in a later
layer still takes up space in the earlier one.
</details>

<details>
<summary>Rocky Linux 10 does not start on my machine</summary>

Rocky Linux 10 needs a CPU of the x86-64-v3 generation (roughly 2013 and later). On an
older or emulated CPU every program in the image dies with
`Fatal glibc error: CPU does not support x86-64-v3`. Use Rocky Linux 9 in that case.
</details>

<details>
<summary>Python</summary>

Install the dependencies into a virtual environment in the build stage and copy the whole
environment to the final stage. It only works there if the same Python version is
installed at the same path, and the environment sits at the same path as in the build
stage.
</details>

<details>
<summary>Java</summary>

Building needs Maven and a JDK; running needs only a JRE, and a "headless" one is enough.
Check with `mvn -version` which Java installation Maven really uses. To separate the
dependency download from the compilation, look at `mvn dependency:go-offline`.
</details>

<details>
<summary>Go</summary>

Read the note about `CGO_ENABLED` in `go/README.md` before you copy an executable from one
image to another. To make the executable itself smaller, look up the `-s` and `-w` linker
flags and `-trimpath`.
</details>

<details>
<summary>Health checks</summary>

`docs/api.md` lists the probe command of each service. For the database, the postgres
image contains `pg_isready`.

On its very first start the postgres image runs a temporary server to execute the init
scripts. That temporary server only listens on a Unix socket. A health check that goes
through the socket can therefore report "healthy" while the services, which connect over
TCP, are still refused. Make your health check use TCP.
</details>

<details>
<summary>The stack starts, but a service keeps restarting</summary>

Read its log: `docker compose logs <service>`. The services say exactly why they give up
(`fatal: ...`). The usual reasons are a wrong `DB_HOST`, a password that differs between
`db` and the service, a database that was not ready yet, and a volume from an earlier
attempt that was initialised with other credentials or without `db/init.sql`.
</details>

<details>
<summary>The database cannot read <code>db/init.sql</code></summary>

The file is read inside the container by the user the database runs as, not by you. Look
at the file permissions on your machine. On a host with SELinux, also look up the `z`
option of bind mounts.
</details>

<details>
<summary>Ending on <code>-ubi-micro</code></summary>

`dnf` can install packages into a directory instead of into the running system
(`--installroot`, together with `--releasever`). A build stage can prepare a directory tree
that way, and the final stage copies it. Red Hat documents the technique for its UBI micro
image, and Rocky Linux builds its own micro image with it.

Check the result with `docker image history`. A file that you copy over an identical file
of the base image is stored twice.
</details>

<details>
<summary>Makefile</summary>

Look up the Compose options `--wait`, `--volumes`, `--rmi` and `--remove-orphans`.
</details>

## What this lab exercises

| Topic from the courses | Where you use it |
|------------------------|------------------|
| Containers, images, registries; containers and virtual machines | review questions 1 and 2; Part 6 |
| `docker run`: tags, port mapping, environment variables, `exec`, `logs`, `inspect` | Parts 1, 2 and 5 |
| Volumes and bind mounts, persistent data | Parts 1, 4 and 5 |
| Writing a Dockerfile; `CMD` and `ENTRYPOINT`; environment variables | Part 2 |
| Layers and the build cache; BuildKit | Parts 2 and 3; stretch goals |
| Multi-stage builds; choosing a base image; small images | Parts 2 and 3 |
| Image-building best practices: `.dockerignore`, pinned versions, non-root user, one concern per container | Part 2; ground rules |
| Docker Compose: services, networks, volumes, health checks, start order | Parts 4 and 5 |
| Docker networking: user-defined bridge, name resolution, published ports | Parts 1, 4 and 5 |
| Docker engine: namespaces and cgroups, resource limits | Part 4; review question 2 |
| Docker registry: tagging, pushing, pulling | Part 6 |
| `docker init`; orchestration with Swarm | stretch goals |

## References

- Docker docs: [Get started with Docker containers](https://docs.docker.com/learn/paths/get-started-with-docker-containers/)
  and [Build and share your own images](https://docs.docker.com/learn/paths/build-and-share-your-own-images/)
- Docker docs: [Building best practices](https://docs.docker.com/build/building/best-practices/),
  [Multi-stage builds](https://docs.docker.com/build/building/multi-stage/),
  [Dockerfile reference](https://docs.docker.com/reference/dockerfile/),
  [Compose file reference](https://docs.docker.com/reference/compose-file/)
- Images: [`postgres`](https://hub.docker.com/_/postgres),
  [`rockylinux/rockylinux`](https://hub.docker.com/r/rockylinux/rockylinux),
  [`registry`](https://hub.docker.com/_/registry)
- Red Hat docs: [Adding software to a UBI container](https://docs.redhat.com/en/documentation/red_hat_enterprise_linux/10/html/building_running_and_managing_containers/adding-software-to-a-ubi-container)
  (the micro image technique)
