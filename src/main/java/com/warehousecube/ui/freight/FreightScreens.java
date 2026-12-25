package com.warehousecube.ui.freight;

import com.warehousecube.ui.shell.ScreenModule;
import com.warehousecube.ui.shell.Sections;
import com.warehousecube.ui.state.Store;

/** Plugs the freight screens into the window: the freight table, the import dialog and the Freight section. */
public final class FreightScreens implements ScreenModule {
    @Override
    public void install(Store store) {
        Sections.registerDialog("freight", FreightDialog::create);
        Sections.registerDialog("import", ImportDialog::create);
        Sections.register("freight", FreightStatusScreen::new);
    }
}
