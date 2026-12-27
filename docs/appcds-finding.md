# AppCDS on this launcher: closed, with the VM's reason

Status: closed 2026-12-27. Do not re-open without a measured reason; the two probes below already spent
four emulator runs between them.

The question was narrow: can our own runtime dump a class-data archive (`classes.jsa`), so a later launch can
map it and skip class-file parsing at startup.

## What is established

1. **The runtime's `bin/java` cannot be executed, and the product never executes it.**
   Probe output from the launch path:

       CDS-PROBE java=.../runtimes/Internal-25/bin/java exists=true exec=false
       CDS-PROBE result=exception IOException: Cannot run program ".../bin/java" ...: error=13, Permission denied

   Two independent reasons, either of which is enough: the unpacked file carries no execute bit, and the app
   targets SDK 34, so Android refuses `execve` of any file inside its own data directory. The game itself runs
   the VM in-process: its log begins `[NATIVE] calling JLI_Launch`, with `libjli.so` dlopen'd and `JLI_Launch`
   called directly (`ZalithLauncher/src/main/jni/jre_launcher.c`), argv handed down from Kotlin.

2. **Dumping through that in-process `JLI_Launch` is refused by the VM, and the reason is the java agent.**
   With `-Xshare:dump -Xlog:cds=info:file=... -XX:SharedArchiveFile=<runtime>/lib/server/classes.jsa` placed at
   the front of the real launch argv, the VM starts, reaches CDS dumping, and stops:

       [NATIVE] calling JLI_Launch
       Error occurred during CDS dumping
       Must enable AllowArchivingWithJavaAgent in order to run Java agent during CDS dumping

   The launcher always attaches the caciocavallo CTC screen agent (`-javaagent:.../cacio-agent.jar`), and HotSpot
   will not archive while an agent is attached unless `-XX:+AllowArchivingWithJavaAgent` is set. No `classes.jsa`
   appeared anywhere under `files/games/runtimes` in that run.

3. **The runtime directory is writable and had no archive to begin with** (`dirWritable=true`,
   `archiveExists=false`), so the refusal is not a permissions problem.

## What would be needed to go further, and why it was not done

Either `-XX:+AllowArchivingWithJavaAgent` on the dump and on every later launch that maps the archive, or a
separate VM start with no agent purely to dump. Both are new machinery on the startup path, and the gain has not
been measured on this hardware. The startup-measurement work that could have justified it (ADPF) was closed
unmeasured at API 30. Re-open only with a number that says startup is worth the complexity.

## Evidence

- `cds-probe` 28138979d (harness copy) and `cds-dump` d43b29e4e (main-based copy); compile check 52175605113 green.
- Harness run 52175603163 (mode=version, API 30): `jli-pulled.txt` carries the refusal above, `cds-archive.txt`
  reads `(no .jsa found)`.
- Earlier runs: 52167172736 (exec refused, `error=13`), 52170412429 (`-Xlog` syntax rejected, VM never started).

## Traps already paid for

- `-Xlog` takes exactly one output. `-Xlog:cds=info:stdout:file=<path>` is rejected as a bad decorator and the VM
  never starts, which looks exactly like a silent failure.
- The harness `mode=native` builds the MojoSDL native test library; a run that launches a real game is `mode=version`.
