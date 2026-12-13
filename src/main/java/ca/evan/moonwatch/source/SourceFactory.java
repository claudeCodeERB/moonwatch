package ca.evan.moonwatch.source;

import ca.evan.moonwatch.config.AppConfig;
import ca.evan.moonwatch.config.SourceConfig;

import java.util.Map;

public final class SourceFactory {

    private SourceFactory() {
    }

    public static ListingSource create(SourceConfig config, Http http, AppConfig app, Map<String, String> env) {
        return switch (config.adapter()) {
            case "shopify" -> new ShopifyStoreSource(config, http);
            case "ronin-api" -> new RoninApiSource(config, http);
            case "shukado" -> new ShukadoSource(config, http);
            case "scholten" -> new ScholtenSource(config, http);
            case "harashobo" -> new HaraShoboSource(config, http);
            case "artsanddesigns" -> new ArtsAndDesignsSource(config, http);
            case "rss" -> new RssSource(config, http);
            case "ebay-browse" -> new EbayBrowseSource(config, http, app.searchTerms(), env);
            default -> throw new SourceSkippedException("no adapter '" + config.adapter() + "' yet");
        };
    }
}
