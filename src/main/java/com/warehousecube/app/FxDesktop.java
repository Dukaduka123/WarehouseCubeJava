package com.warehousecube.app;

import com.warehousecube.ui.MainApp;
import java.io.File;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import javafx.application.Platform;
import javafx.stage.FileChooser;
import javafx.stage.Stage;

/**
 * The system's file dialogs on the application's window. The backend asks from its own
 * threads; the dialog is shown on the interface thread and the asking thread waits for it.
 */
final class FxDesktop implements Desktop {
    private volatile File lastFolder;

    @Override
    public String saveDialog(String filename, List<String> types) {
        return ask(() -> {
            FileChooser chooser = chooser(types);
            chooser.setInitialFileName(filename);
            return chooser.showSaveDialog(stage());
        });
    }

    @Override
    public String openDialog(List<String> types) {
        return ask(() -> chooser(types).showOpenDialog(stage()));
    }

    private static Stage stage() {
        MainApp app = MainApp.current();
        return app == null ? null : app.stage();
    }

    /** A dialog with the kinds of file offered: each is written "Name (*.ext)". */
    private FileChooser chooser(List<String> types) {
        FileChooser chooser = new FileChooser();
        for (String type : types) {
            int open = type.lastIndexOf('(');
            int close = type.lastIndexOf(')');
            String pattern = open >= 0 && close > open ? type.substring(open + 1, close) : "*.*";
            chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter(type, pattern.split(";")));
        }
        File folder = lastFolder;
        if (folder != null && folder.isDirectory()) {
            chooser.setInitialDirectory(folder);
        }
        return chooser;
    }

    private String ask(Supplier<File> dialog) {
        File chosen;
        if (Platform.isFxApplicationThread()) {
            chosen = dialog.get();
        } else {
            CompletableFuture<File> answer = new CompletableFuture<>();
            Platform.runLater(() -> {
                try {
                    answer.complete(dialog.get());
                } catch (RuntimeException e) {
                    answer.completeExceptionally(e);
                }
            });
            chosen = answer.join();
        }
        if (chosen == null) {
            return null;
        }
        if (chosen.getParentFile() != null) {
            lastFolder = chosen.getParentFile();
        }
        return chosen.getPath();
    }
}
