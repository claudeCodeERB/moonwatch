package ca.evan.moonwatch.cli;

import ca.evan.moonwatch.config.AppConfig;
import ca.evan.moonwatch.config.Workspace;
import ca.evan.moonwatch.cost.FxRates;
import ca.evan.moonwatch.listing.JsonlStore;
import ca.evan.moonwatch.listing.Listing;
import ca.evan.moonwatch.listing.RunState;
import ca.evan.moonwatch.reference.ReferenceData;
import ca.evan.moonwatch.source.Http;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.function.Supplier;

public final class Toolkit {

    private final Workspace workspace;
    private final AppConfig config;
    private final Clock clock;
    private final Http http;
    private final Downloader downloader;
    private final Supplier<FxRates> fxSupplier;
    private FxRates fx;
    private ReferenceData reference;

    public Toolkit(Workspace workspace, Clock clock, Http http, Downloader downloader, Supplier<FxRates> fxSupplier) {
        this.workspace = workspace;
        this.config = workspace.appConfig();
        this.clock = clock;
        this.http = http;
        this.downloader = downloader;
        this.fxSupplier = fxSupplier;
    }

    public static Toolkit live(Workspace workspace) {
        AppConfig config = workspace.appConfig();
        Http http = new Http(config.fetch().userAgent(), config.fetch().minDelayMillis(), config.fetch().timeoutSeconds());
        Clock clock = Clock.systemUTC();
        return new Toolkit(workspace, clock, http, http::getBytes,
                () -> FxRates.load(workspace.work(), http, LocalDate.now(clock)));
    }

    public Workspace workspace() {
        return workspace;
    }

    public AppConfig config() {
        return config;
    }

    public Instant now() {
        return clock.instant();
    }

    public Clock clock() {
        return clock;
    }

    public Http http() {
        return http;
    }

    public Downloader downloader() {
        return downloader;
    }

    public FxRates fx() {
        if (fx == null) {
            fx = fxSupplier.get();
        }
        return fx;
    }

    public ReferenceData reference() {
        if (reference == null) {
            reference = ReferenceData.load(workspace);
        }
        return reference;
    }

    public JsonlStore<Listing> listingStore() {
        return new JsonlStore<>(workspace.data("listings.jsonl"), Listing.class);
    }

    public List<Listing> listings() {
        return listingStore().readAll();
    }

    public void saveListings(List<Listing> listings) {
        listingStore().rewrite(listings, Comparator.comparing(Listing::id));
    }

    public RunState runState() {
        return RunState.load(workspace.work("run-state.json"), now());
    }

    public void save(RunState state) {
        state.save(workspace.work("run-state.json"));
    }
}
