package dev.hollowpath.hook;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class HollowPathExpansionTest {

    @Test
    void parsesSimpleAndUnderscoredMazeIdsFromRight() {
        var q1 = HollowPathExpansion.parseTopQuery("top_hedge_1_name");
        assertNotNull(q1);
        assertEquals("hedge", q1.mazeId());
        assertEquals(1, q1.rank());
        assertEquals("name", q1.field());

        var q2 = HollowPathExpansion.parseTopQuery("top_ice_cavern_10_time");
        assertNotNull(q2);
        assertEquals("ice_cavern", q2.mazeId());
        assertEquals(10, q2.rank());
        assertEquals("time", q2.field());
    }

    @Test
    void rejectsOutOfRangeRanksAndMalformedQueries() {
        assertNull(HollowPathExpansion.parseTopQuery("top_hedge_0_name"));
        assertNull(HollowPathExpansion.parseTopQuery("top_hedge_11_time"));
        assertNull(HollowPathExpansion.parseTopQuery("top_hedge_abc_name"));
        assertNull(HollowPathExpansion.parseTopQuery("top_onlytwo"));
    }
}
