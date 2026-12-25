package com.warehousecube.ui.wh;

import com.warehousecube.ui.shell.ScreenModule;
import com.warehousecube.ui.shell.Sections;
import com.warehousecube.ui.state.Store;

/** The screens of the pallet workflow: Pallets, Consolidation, Load Planner, Loading Mode and Results. */
public final class WhScreens implements ScreenModule {
    @Override
    public void install(Store store) {
        Sections.register("pallets", () -> new PalletsScreen(store));
        Sections.register("consolidation", () -> new ConsolidationScreen(store));
        Sections.register("planner", () -> new PlannerScreen(store));
        Sections.register("loading", () -> new LoadingScreen(store));
        Sections.register("results", () -> new WhResultsScreen(store));
    }
}
