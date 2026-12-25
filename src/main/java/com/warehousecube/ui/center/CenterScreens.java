package com.warehousecube.ui.center;

import com.warehousecube.ui.shell.ScreenModule;
import com.warehousecube.ui.shell.Sections;
import com.warehousecube.ui.state.Store;

/** The middle of the Truck section: the 3D view of the truck and the panel under it. */
public final class CenterScreens implements ScreenModule {
    @Override
    public void install(Store store) {
        Sections.register(Sections.TRUCK_CENTER, CenterPanel::new);
    }
}
