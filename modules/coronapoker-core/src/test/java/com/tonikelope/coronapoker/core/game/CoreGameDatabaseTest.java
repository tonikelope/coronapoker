package com.tonikelope.coronapoker.core.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tonikelope.coronapoker.core.DatabaseService;
import java.nio.file.Path;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class CoreGameDatabaseTest {

    @TempDir
    Path temporary;

    @Test
    void failedBackfillRollsBackAndCanBeRetried() throws Exception {
        try (DatabaseService db = new DatabaseService(temporary.resolve("retry.sqlite").toString())) {
            db.start();
            try (Statement s = db.connection().createStatement()) {
                s.execute("CREATE TABLE game(id INTEGER PRIMARY KEY)");
                s.execute("CREATE TABLE hand(id INTEGER PRIMARY KEY,id_game INTEGER)");
                s.execute("INSERT INTO game VALUES (1)");
                s.execute("INSERT INTO hand VALUES (10,1)");
                s.execute("CREATE TRIGGER blocked BEFORE UPDATE ON game BEGIN SELECT RAISE(ABORT,'blocked'); END");
                org.junit.jupiter.api.Assertions.assertThrows(java.sql.SQLException.class,
                        () -> CoreGameDatabase.upgradeSwingHistory(db.connection()));
                try (ResultSet rs = s.executeQuery("SELECT count(*) FROM pragma_table_info('game')")) {
                    assertTrue(rs.next());
                    assertEquals(1, rs.getInt(1));
                }
                s.execute("DROP TRIGGER blocked");
            }
            db.releaseConnection();
            try (Statement s = db.connection().createStatement();
                    ResultSet rs = s.executeQuery("SELECT seats_verified FROM game")) {
                assertTrue(rs.next());
                assertEquals(1, rs.getInt(1));
            }
        }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void swingHistoryUpgradesOnFirstOpenAndSurvivesReopen(boolean interrupted) throws Exception {
        try (DatabaseService db = new DatabaseService(temporary.resolve("swing.sqlite").toString())) {
            db.start();
            try (Statement s = db.connection().createStatement()) {
                s.execute("CREATE TABLE game(id INTEGER PRIMARY KEY)");
                s.execute("CREATE TABLE hand(id INTEGER PRIMARY KEY, id_game INTEGER, counter INTEGER)");
                s.execute("CREATE TABLE balance(id INTEGER PRIMARY KEY, id_hand INTEGER, player TEXT)");
                s.execute("CREATE TABLE action(id INTEGER PRIMARY KEY, id_hand INTEGER, player TEXT, round INTEGER, action INTEGER)");
                s.execute("INSERT INTO game VALUES (1),(2)");
                s.execute("INSERT INTO hand VALUES (10,1,1)");
                s.execute("INSERT INTO balance VALUES (1,10,'Alice')");
                if (interrupted) s.execute("ALTER TABLE game ADD seats_verified INTEGER NOT NULL DEFAULT 0");
                if (interrupted) {
                    s.execute("CREATE TABLE disputed_hands(id INTEGER PRIMARY KEY, id_hand INTEGER, reason TEXT)");
                    s.execute("INSERT INTO disputed_hands VALUES (1,10,'legacy')");
                }
            }
            db.releaseConnection();
            try (Statement s = db.connection().createStatement();
                    ResultSet rs = s.executeQuery("SELECT reason,receipt_nicks,evidence_text,evidence_path FROM disputed_hands")) {
                assertEquals(interrupted, rs.next());
                if (interrupted) {
                    assertEquals("legacy", rs.getString(1));
                    for (int i = 2; i <= 4; i++) assertEquals("", rs.getString(i));
                }
            }
            new CoreGameDatabase(db);
            for (int pass = 0; pass < 2; pass++) {
                db.releaseConnection();
                try (Statement s = db.connection().createStatement()) {
                    try (ResultSet rs = s.executeQuery("SELECT seats_verified, imported, imported_from, ugi, local, private, recover_settings, blinds_time_type FROM game ORDER BY id")) {
                        assertTrue(rs.next());
                        assertEquals(1, rs.getInt(1));
                        assertEquals(0, rs.getInt(2));
                        assertEquals(0, rs.getInt(8));
                        assertTrue(rs.next());
                        assertEquals(0, rs.getInt(1));
                    }
                    try (ResultSet rs = s.executeQuery("SELECT rebuy_count, hand_id_b64 FROM balance JOIN hand ON hand.id=balance.id_hand WHERE player='Alice'")) {
                        assertTrue(rs.next());
                        assertEquals(0, rs.getInt(1));
                    }
                    s.execute("SELECT record_b64,sig_b64 FROM action");
                    if (pass == 0) s.execute("INSERT INTO hand VALUES (11,2,1,NULL)");
                }
                new CoreGameDatabase(db);
            }
        }
    }


    @Test
    void seatProvenanceMigrationTrustsOnlyExistingLocalHistory()
            throws Exception {
        try (DatabaseService database = new DatabaseService(
                temporary.resolve("old-schema.sqlite").toString())) {
            database.start();
            try (Statement statement = database.connection().createStatement()) {
                statement.execute("CREATE TABLE game(id INTEGER PRIMARY KEY, "
                        + "imported INTEGER NOT NULL DEFAULT 0)");
                statement.execute("CREATE TABLE hand(id INTEGER PRIMARY KEY, "
                        + "id_game INTEGER, counter INTEGER)");
                statement.execute("INSERT INTO game(id, imported) VALUES (1,0),(2,1)");
                statement.execute("INSERT INTO hand(id,id_game,counter) VALUES "
                        + "(10,1,1),(20,2,1)");
            }

            new CoreGameDatabase(database);

            try (Statement statement = database.connection().createStatement();
                    ResultSet rs = statement.executeQuery(
                            "SELECT id,seats_verified FROM game ORDER BY id")) {
                rs.next();
                assertEquals(1, rs.getInt("id"));
                assertEquals(1, rs.getInt("seats_verified"));
                rs.next();
                assertEquals(2, rs.getInt("id"));
                assertEquals(0, rs.getInt("seats_verified"));
            }
        }
    }

    @Test
    void newGameRowsStartWithoutBorrowedSeatProvenance() throws Exception {
        try (DatabaseService database = new DatabaseService(
                temporary.resolve("new-schema.sqlite").toString())) {
            database.start();
            new CoreGameDatabase(database);
            try (Statement statement = database.connection().createStatement()) {
                statement.execute("INSERT INTO game(id) VALUES (1)");
                try (ResultSet rs = statement.executeQuery(
                        "SELECT seats_verified FROM game WHERE id=1")) {
                    rs.next();
                    assertEquals(0, rs.getInt("seats_verified"));
                }
            }
        }
    }

    @Test
    void disputedHandMigrationAddsReceiptIdentityManifest()
            throws Exception {
        try (DatabaseService database = new DatabaseService(
                temporary.resolve("old-disputes.sqlite").toString())) {
            database.start();
            try (Statement statement = database.connection().createStatement()) {
                statement.execute("CREATE TABLE disputed_hands("
                        + "id INTEGER PRIMARY KEY, id_hand INTEGER NOT NULL, "
                        + "timestamp INTEGER NOT NULL, receipts BLOB NOT NULL, "
                        + "local_h BLOB NOT NULL, reason TEXT)");
            }

            new CoreGameDatabase(database);

            Set<String> found = new HashSet<>();
            try (Statement statement = database.connection().createStatement();
                    ResultSet rs = statement.executeQuery(
                            "PRAGMA table_info(disputed_hands)")) {
                while (rs.next()) {
                    String name = rs.getString("name");
                    if (Set.of("receipt_nicks", "evidence_text",
                            "evidence_path").contains(name)) {
                        found.add(name);
                        assertEquals(1, rs.getInt("notnull"));
                    }
                }
            }
            assertTrue(found.containsAll(Set.of("receipt_nicks",
                    "evidence_text", "evidence_path")));
        }
    }
}
