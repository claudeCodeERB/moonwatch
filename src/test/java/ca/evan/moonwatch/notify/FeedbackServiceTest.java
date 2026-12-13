package ca.evan.moonwatch.notify;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FeedbackServiceTest {

    @Test
    void TC01_replyStartingWithGood_parse_returnsGoodCallWithNoteAndDropsQuote() {
        FeedbackService.Rating rating = FeedbackService.parse("Good - bought it, thanks\nCondition was as described.\n\nOn Sun, Dec 13 moonwatch wrote:\n> [Moon] #61").orElseThrow();

        assertEquals("GOOD_CALL", rating.rating());
        assertEquals("bought it, thanks Condition was as described.", rating.note());
    }

    @Test
    void TC02_replyWithoutRating_parse_returnsEmpty() {
        assertTrue(FeedbackService.parse("Can you check the margins?").isEmpty());
    }
}
