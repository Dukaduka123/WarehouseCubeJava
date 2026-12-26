package com.warehousecube.ui.truck;

import com.warehousecube.ui.kit.Theme;
import com.warehousecube.ui.kit.Tid;
import java.util.ArrayList;
import java.util.List;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.layout.Pane;
import javafx.scene.layout.Region;
import javafx.stage.Stage;

/**
 * The table of freight not loaded, long lists: the table that builds only the rows in view must
 * stand exactly as the table that builds every row. Both are shown with the same records at
 * several widths and scrolled; the height of the whole and the place, size and text of every cell
 * in view are compared. A list of 9,000 records is then shown and scrolled, with the time it took.
 *
 * <p>Run it as a program; it prints one line a check and exits with 1 when a check failed.
 */
public final class UnplacedTableCheck {
    private static int failed;

    private UnplacedTableCheck() {
    }

    public static void main(String[] args) {
        Platform.startup(() -> {
            try {
                run();
            } catch (Throwable t) {
                t.printStackTrace();
                failed++;
            }
            System.out.println(failed == 0 ? "ALL CHECKS PASSED" : failed + " CHECK(S) FAILED");
            System.exit(failed == 0 ? 0 : 1);
        });
    }

    private static void check(String what, boolean ok) {
        System.out.println((ok ? "ok      " : "FAILED  ") + what);
        if (!ok) {
            failed++;
        }
    }

    private static List<ResultsModel.UnplacedRow> records(int n) {
        String[] why = {"It does not fit in the space that is left.",
            "Not reached: the search stopped at its time limit before this unit was tried, so it may still fit.",
            "Too heavy for the payload that is left.", ""};
        String[] names = {"Carton 24", "Engineered hardwood flooring, pallet of 40 boxes, oak, natural finish", "Queen mattress, boxed",
            "Pantry cabinet, 18 x 84 in, assembled, with a name that runs on and on"};
        List<ResultsModel.UnplacedRow> rows = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            rows.add(new ResultsModel.UnplacedRow("k" + i, "SKU-" + (10000 + i * 37), names[i % 4] + (i % 7 == 0 ? " " + i : ""), 1 + i % 13,
                    (12 + i % 30) + " × 14 × 8 in", i % 5 == 0 ? "—" : (20 + i) + " lb", why[i % 4]));
        }
        return rows;
    }

    private static void run() {
        List<ResultsModel.UnplacedRow> rows = records(400);
        UnplacedTable full = new UnplacedTable(rows, false);
        UnplacedTable windowed = new UnplacedTable(rows, true);
        Pane root = new Pane(full, windowed);
        Scene scene = new Scene(root, 1900, 700);
        Theme.install(scene);
        root.getStylesheets().add(Bits.class.getResource("truck.css").toExternalForm());
        Stage stage = new Stage();
        stage.setScene(scene);
        stage.show();

        for (double width : new double[] {320, 482, 535, 642, 902}) {
            for (double at : new double[] {0, 0.37, 1}) {
                full.resizeRelocate(0, 0, width, 256);
                windowed.resizeRelocate(950, 0, width, 256);
                settle(root);
                full.setVvalue(at);
                windowed.setVvalue(at);
                settle(root);
                String where = "at width " + width + ", scrolled to " + at + ": ";
                check(where + "the table is as high as with every row built (" + full.body().getHeight() + ")",
                        full.body().getHeight() == windowed.body().getHeight() && full.prefHeight(width) == windowed.prefHeight(width));
                List<Label> all = cells(full.body());
                int seen = 0;
                int same = 0;
                String first = null;
                for (Label cell : cells(windowed.body())) {
                    if (cell.getOpacity() == 0) {
                        continue;
                    }
                    seen++;
                    boolean twin = false;
                    for (Label other : all) {
                        if (other.getText().equals(cell.getText()) && other.getLayoutX() == cell.getLayoutX() && other.getLayoutY() == cell.getLayoutY()
                                && other.getWidth() == cell.getWidth() && other.getHeight() == cell.getHeight()
                                && other.getTranslateY() == cell.getTranslateY()) {
                            twin = true;
                            break;
                        }
                    }
                    if (twin) {
                        same++;
                    } else if (first == null) {
                        first = "'" + cell.getText() + "' at " + cell.getLayoutX() + ", " + cell.getLayoutY() + ", " + cell.getWidth() + " x " + cell.getHeight();
                        for (Label other : all) {
                            if (other.getText().equals(cell.getText())) {
                                first += ", there at " + other.getLayoutX() + ", " + other.getLayoutY() + ", " + other.getWidth() + " x " + other.getHeight();
                                break;
                            }
                        }
                    }
                }
                check(where + "every cell built stands where it stands with every row built (" + same + " of " + seen
                        + (first == null ? "" : "; not " + first) + ")", seen > 6 && same == seen);
                // the rows that can be seen are all there
                double top = windowed.getVvalue() * (windowed.body().getHeight() - windowed.getViewportBounds().getHeight());
                double bottom = top + windowed.getViewportBounds().getHeight();
                int expected = 0;
                for (Node n : Tid.findAll(full, "unplaced-row")) {
                    if (n.getLayoutY() + ((Region) n).getHeight() > top && n.getLayoutY() < bottom) {
                        expected++;
                    }
                }
                int there = 0;
                int built = 0;
                for (Node n : Tid.findAll(windowed, "unplaced-row")) {
                    built++;
                    if (n.getLayoutY() + ((Region) n).getHeight() > top && n.getLayoutY() < bottom) {
                        there++;
                    }
                }
                check(where + "the rows in view are built (" + there + " of " + expected + "), and few besides (" + built + " built of " + rows.size() + ")",
                        there == expected && expected > 0 && built < 60);
            }
        }

        long t0 = System.nanoTime();
        UnplacedTable big = new UnplacedTable(records(9000));
        root.getChildren().setAll(big);
        big.resizeRelocate(0, 0, 482, 256);
        settle(root);
        double shown = (System.nanoTime() - t0) / 1e6;
        t0 = System.nanoTime();
        for (int i = 0; i <= 50; i++) {
            big.setVvalue(i / 50.0);
            settle(root);
        }
        double scrolled = (System.nanoTime() - t0) / 1e6 / 51;
        System.out.println(String.format(java.util.Locale.ROOT, "MEASURE 9,000 records: %.0f ms to build and lay out the table, %.1f ms a scroll position, %d rows built",
                shown, scrolled, Tid.findAll(big, "unplaced-row").size()));
        check("a list of 9,000 records is shown in under two seconds", shown < 2000);
        check("and scrolls in under 50 ms a position", scrolled < 50);
    }

    private static void settle(Pane root) {
        for (int i = 0; i < 3; i++) {
            root.applyCss();
            for (Node n : root.getChildren()) {
                ((Region) n).layout();
            }
        }
    }

    private static List<Label> cells(Region body) {
        List<Label> out = new ArrayList<>();
        for (Node n : body.getChildrenUnmodifiable()) {
            if (n instanceof Label l) {
                out.add(l);
            }
        }
        return out;
    }
}
