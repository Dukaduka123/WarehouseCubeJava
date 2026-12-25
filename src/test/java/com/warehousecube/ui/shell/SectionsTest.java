package com.warehousecube.ui.shell;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.warehousecube.ui.state.FakeBackend;
import com.warehousecube.ui.state.FakeHost;
import com.warehousecube.ui.state.Store;
import com.warehousecube.ui.state.TestLoop;
import javafx.scene.Node;
import javafx.scene.layout.Region;
import org.junit.jupiter.api.Test;

class SectionsTest {
    @Test
    void nothingIsMadeForAPlaceWithoutAScreen() {
        assertFalse(Sections.isRegistered("test.nothing"));
        assertNull(Sections.create("test.nothing", null));
        assertNull(Sections.createDialog("test.nothing", null));
    }

    @Test
    void aScreenIsMadeAnewEachTime() {
        Sections.register("test.screen", () -> new Region());
        try {
            assertTrue(Sections.isRegistered("test.screen"));
            Node first = Sections.create("test.screen", null);
            Node second = Sections.create("test.screen", null);
            assertNotSame(first, second);
        } finally {
            Sections.unregister("test.screen");
        }
        assertFalse(Sections.isRegistered("test.screen"));
    }

    @Test
    void aScreenCanBeMadeFromTheStore() {
        TestLoop loop = new TestLoop();
        Store store = new Store(new FakeBackend(), loop, new FakeHost(loop));
        Store[] given = new Store[1];
        Sections.register("test.store", s -> {
            given[0] = s;
            return new Region();
        });
        try {
            Sections.create("test.store", store);
            assertSame(store, given[0]);
        } finally {
            Sections.unregister("test.store");
        }
    }

    @Test
    void theLaterRegistrationCounts() {
        Region a = new Region();
        Region b = new Region();
        Sections.register("test.twice", () -> a);
        Sections.register("test.twice", () -> b);
        try {
            assertSame(b, Sections.create("test.twice", null));
        } finally {
            Sections.unregister("test.twice");
        }
    }
}
