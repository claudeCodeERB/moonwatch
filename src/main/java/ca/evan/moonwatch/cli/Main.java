package ca.evan.moonwatch.cli;

import ca.evan.moonwatch.assessment.ObservedComps;
import ca.evan.moonwatch.assessment.Preparer;
import ca.evan.moonwatch.config.AppConfig;
import ca.evan.moonwatch.config.SourceConfig;
import ca.evan.moonwatch.config.Workspace;
import ca.evan.moonwatch.decision.DecideService;
import ca.evan.moonwatch.filter.Ingestor;
import ca.evan.moonwatch.listing.JsonlStore;
import ca.evan.moonwatch.listing.RunLogEntry;
import ca.evan.moonwatch.listing.RunState;
import ca.evan.moonwatch.listing.SourceHealth;
import ca.evan.moonwatch.notify.DigestService;
import ca.evan.moonwatch.notify.Feedback;
import ca.evan.moonwatch.notify.FeedbackService;
import ca.evan.moonwatch.notify.Notification;
import ca.evan.moonwatch.notify.Outbox;
import ca.evan.moonwatch.notify.OutboxEmail;
import ca.evan.moonwatch.reference.ReferenceChecker;
import ca.evan.moonwatch.source.FetchService;
import ca.evan.moonwatch.source.SourceFactory;
import ca.evan.moonwatch.util.Json;
import picocli.CommandLine;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;

@Command(name = "moonwatch", mixinStandardHelpOptions = true,
        subcommands = {Main.Preflight.class, Main.Fetch.class, Main.Ingest.class, Main.Prepare.class, Main.Decide.class,
                Main.FeedbackCommand.class, Main.Digest.class, Main.Reassess.class, Main.MarkSent.class, Main.Finish.class,
                Main.CheckReference.class})
public class Main {

    @Option(names = "--root", defaultValue = ".", scope = CommandLine.ScopeType.INHERIT)
    Path root;

    public static void main(String[] args) {
        System.exit(new CommandLine(new Main()).execute(args));
    }

    static Toolkit toolkit(Main parent) {
        return Toolkit.live(Workspace.at(parent.root));
    }

    abstract static class Base implements Callable<Integer> {
        @CommandLine.ParentCommand
        Main parent;
    }

    @Command(name = "preflight", description = "Print the run plan.")
    static class Preflight extends Base {
        @Override
        public Integer call() {
            Toolkit toolkit = toolkit(parent);
            AppConfig config = toolkit.config();
            Instant now = toolkit.now();
            Map<String, SourceHealth> health = SourceHealth.read(toolkit.workspace().data("source-health.json"));
            List<SourceConfig> sources = toolkit.workspace().sources();
            System.out.println("Sources due: " + String.join(", ", FetchService.due(sources, health, now).stream().map(SourceConfig::code).toList()));
            System.out.println("Email alert sources: " + String.join(", ", sources.stream()
                    .filter(s -> s.enabled() && s.adapter().equals("email")).map(SourceConfig::code).toList()));
            System.out.println("Disabled sources: " + String.join(", ", sources.stream().filter(s -> !s.enabled())
                    .map(s -> s.code() + (s.note() == null ? "" : " (" + s.note() + ")")).toList()));
            int left = Math.max(0, config.analysis().maxPerDay() - new Preparer(toolkit).analysesToday());
            System.out.println("Analyses left today: " + left + " (max " + config.analysis().maxPerRun() + " per run)");
            System.out.println("Digest due: " + new DigestService(toolkit).due());
            List<Notification> notifications = new JsonlStore<>(toolkit.workspace().data("notifications.jsonl"), Notification.class).readAll();
            List<String> threads = notifications.stream()
                    .filter(n -> n.kind().equals("ALERT") && n.sentAt() != null && n.sentAt().isAfter(now.minus(Duration.ofDays(30))))
                    .map(Notification::gmailThreadId).distinct().toList();
            System.out.println("Feedback thread ids: " + (threads.isEmpty() ? "none" : String.join(", ", threads)));
            List<RunLogEntry> runs = new JsonlStore<>(toolkit.workspace().data("run-log.jsonl"), RunLogEntry.class).readAll();
            System.out.println("Last run ended: " + (runs.isEmpty() ? "never" : runs.getLast().endedAt()));
            System.out.println("Notify to: " + (config.notifyConfigured() ? config.notification().to() : "NOT CONFIGURED, alerts cannot be sent"));
            RunState state = toolkit.runState();
            toolkit.save(state);
            return 0;
        }
    }

    @Command(name = "fetch", description = "Fetch every due web source.")
    static class Fetch extends Base {
        @Option(names = "--source", description = "Only these source codes")
        List<String> only = new ArrayList<>();
        @Option(names = "--force", description = "Ignore each source's cadence")
        boolean force;

        @Override
        public Integer call() {
            Toolkit toolkit = toolkit(parent);
            FetchService service = new FetchService(toolkit,
                    source -> SourceFactory.create(source, toolkit.http(), toolkit.config(), System.getenv()));
            service.run(only, force).forEach(System.out::println);
            return 0;
        }
    }

    @Command(name = "ingest", description = "Filter, deduplicate and store fetched listings and alert emails.")
    static class Ingest extends Base {
        @Option(names = "--extracted", description = "Ingest work/inbox/extracted only")
        boolean extracted;

        @Override
        public Integer call() {
            Ingestor.Report report = new Ingestor(toolkit(parent)).ingest(extracted);
            report.lines.forEach(System.out::println);
            System.out.printf("Received %d, new candidates %d, filtered %d, irrelevant %d, updated %d, expired %d%n",
                    report.received, report.newCandidates, report.filtered, report.irrelevant, report.updated, report.expired);
            if (!report.unparsed.isEmpty()) {
                System.out.println("Unparsed emails needing extraction into work/inbox/extracted/:");
                report.unparsed.forEach(u -> System.out.println("  " + u));
            }
            return 0;
        }
    }

    @Command(name = "prepare", description = "Write candidate folders for assessment.")
    static class Prepare extends Base {
        @Option(names = "--source", description = "Prepare only candidates from this source.")
        String source;

        @Override
        public Integer call() {
            List<String> prepared = new Preparer(toolkit(parent)).prepare(source);
            if (prepared.isEmpty()) {
                System.out.println("No candidates to assess.");
            } else {
                System.out.println("Prepared " + prepared.size() + " candidates in work/candidates/:");
                prepared.forEach(id -> System.out.println("  " + id));
            }
            return 0;
        }
    }

    @Command(name = "decide", description = "Validate assessments, apply decision rules and render alerts.")
    static class Decide extends Base {
        @Override
        public Integer call() {
            DecideService.Result result = new DecideService(toolkit(parent)).decide();
            result.lines.forEach(System.out::println);
            result.alerts.forEach(a -> System.out.println("Outbox: " + a));
            if (!result.schemaErrors.isEmpty()) {
                System.out.println("Schema errors: fix these files once, then run decide again.");
                result.schemaErrors.forEach((file, errors) -> {
                    System.out.println("  " + file);
                    errors.forEach(e -> System.out.println("    " + e));
                });
                return 2;
            }
            System.out.println(result.alerts.isEmpty() ? "No alerts." : result.alerts.size() + " alert(s) in work/outbox/.");
            return 0;
        }
    }

    @Command(name = "feedback", description = "Record good/bad replies saved in work/inbox/feedback/.")
    static class FeedbackCommand extends Base {
        @Override
        public Integer call() {
            List<Feedback> added = new FeedbackService(toolkit(parent)).ingest();
            System.out.println("Feedback recorded: " + added.size());
            return 0;
        }
    }

    @Command(name = "digest", description = "Render the weekly newsletter of the top 5 open prints when due.")
    static class Digest extends Base {
        @Option(names = "--force")
        boolean force;

        @Override
        public Integer call() {
            Toolkit toolkit = toolkit(parent);
            DigestService digest = new DigestService(toolkit);
            if (!force && !digest.due()) {
                System.out.println("Digest not due.");
                return 0;
            }
            System.out.println("Outbox: " + Outbox.write(toolkit.workspace().work("outbox"), digest.render()));
            return 0;
        }
    }

    @Command(name = "reassess", description = "Queue an open listing to be prepared and assessed again on the next run.")
    static class Reassess extends Base {
        @Option(names = "--listing", required = true)
        String listing;

        @Override
        public Integer call() {
            if (!new Preparer(toolkit(parent)).requeue(listing)) {
                System.out.println("No open listing with id " + listing + ".");
                return 1;
            }
            System.out.println("Queued " + listing + " for assessment on the next run.");
            return 0;
        }
    }

    @Command(name = "mark-sent", description = "Record a sent outbox email.")
    static class MarkSent extends Base {
        @Option(names = "--file", required = true)
        Path file;
        @Option(names = "--message-id", required = true)
        String messageId;
        @Option(names = "--thread-id", required = true)
        String threadId;

        @Override
        public Integer call() throws IOException {
            Toolkit toolkit = toolkit(parent);
            Path outboxFile = file.isAbsolute() || Files.exists(file) ? file : toolkit.workspace().work("outbox").resolve(file);
            OutboxEmail email = Json.MAPPER.readValue(outboxFile.toFile(), OutboxEmail.class);
            new JsonlStore<>(toolkit.workspace().data("notifications.jsonl"), Notification.class)
                    .append(List.of(new Notification(email.kind(), email.listingIds(), messageId, threadId, toolkit.now())));
            Path sent = toolkit.workspace().work("sent");
            Files.createDirectories(sent);
            Files.move(outboxFile, sent.resolve(outboxFile.getFileName()), StandardCopyOption.REPLACE_EXISTING);
            RunState state = toolkit.runState();
            state.add("emails_sent", 1);
            toolkit.save(state);
            System.out.println("Recorded " + email.kind() + " " + messageId);
            return 0;
        }
    }

    @Command(name = "finish", description = "Append the run log entry and rewrite data/observed-comps.csv.")
    static class Finish extends Base {
        @Option(names = "--error")
        String error;

        @Override
        public Integer call() {
            Toolkit toolkit = toolkit(parent);
            RunState state = toolkit.runState();
            if (error != null) {
                state.errors.add(error);
            }
            Map<String, SourceHealth> health = SourceHealth.read(toolkit.workspace().data("source-health.json"));
            health.forEach((code, h) -> {
                if (h.lastFetchAt() != null && !h.lastFetchAt().isBefore(state.startedAt) && h.lastError() != null
                        && !h.lastError().startsWith("skipped")) {
                    state.errors.add(code + ": " + h.lastError());
                }
            });
            RunLogEntry entry = new RunLogEntry(state.startedAt, toolkit.now(), state.counts,
                    state.counts.getOrDefault("prepared", 0), state.errors);
            new JsonlStore<>(toolkit.workspace().data("run-log.jsonl"), RunLogEntry.class).append(List.of(entry));
            ObservedComps.load(toolkit).writeCsv(toolkit.workspace().data("observed-comps.csv"));
            try {
                Files.deleteIfExists(toolkit.workspace().work("run-state.json"));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            System.out.printf("run: %s (%d new, %d alerts)%n", toolkit.now(), state.counts.getOrDefault("new_candidates", 0),
                    state.counts.getOrDefault("alerts", 0));
            return 0;
        }
    }

    @Command(name = "check-reference", description = "Validate the reference CSV files.")
    static class CheckReference extends Base {
        @Override
        public Integer call() {
            List<String> errors = ReferenceChecker.check(Workspace.at(parent.root));
            errors.forEach(System.out::println);
            System.out.println(errors.isEmpty() ? "Reference data OK." : errors.size() + " problem(s).");
            return errors.isEmpty() ? 0 : 1;
        }
    }
}
