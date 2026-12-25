package com.warehousecube.ui.truck;

import com.warehousecube.ui.shell.ScreenModule;
import com.warehousecube.ui.shell.Sections;
import com.warehousecube.ui.state.Store;

/** The side panels of the Truck section and the dialogs for adding and editing a truck. */
public final class TruckScreens implements ScreenModule {
    @Override
    public void install(Store store) {
        Sections.register(Sections.TRUCK_LEFT, LeftPanel::new);
        Sections.register(Sections.TRUCK_RIGHT, ResultsPanel::new);
        Sections.registerDialog("addTruck", TruckDialogs::addTruck);
        Sections.registerDialog("editTruck", TruckDialogs::editTruck);
    }
}
