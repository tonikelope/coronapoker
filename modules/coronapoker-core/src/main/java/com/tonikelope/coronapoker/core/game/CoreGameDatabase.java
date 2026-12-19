/* Copyright (C) 2026 tonikelope; GPLv3 or later. */
package com.tonikelope.coronapoker.core.game;

import com.tonikelope.coronapoker.HandCreateTransaction;
import com.tonikelope.coronapoker.core.DatabaseService;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Objects;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

/** Game persistence adapter backed by the process-owned database service. */
public final class CoreGameDatabase implements GameDatabase {

    private static final Logger LOGGER = Logger.getLogger(
            CoreGameDatabase.class.getName());
    private final DatabaseService database;
    private final int recoveryGameId;
    private final Supplier<String> recoverySettings;

    public CoreGameDatabase(DatabaseService database) throws SQLException {
        this(database, -1);
    }

    public CoreGameDatabase(DatabaseService database, int recoveryGameId)
            throws SQLException {
        this(database, recoveryGameId, null);
    }

    public CoreGameDatabase(DatabaseService database, int recoveryGameId,
            Supplier<String> recoverySettings) throws SQLException {
        this.database = Objects.requireNonNull(database, "database");
        this.recoveryGameId = recoveryGameId;
        this.recoverySettings = recoverySettings;
        synchronized (database.lock()) {
            ensureSchema(database.connection());
        }
    }

    @Override public Object lock() { return database.lock(); }
    @Override public Connection connection() throws SQLException {
        return database.connection();
    }
    @Override public String databaseLocation() {
        return database.databaseLocation();
    }
    @Override public int recoveryGameId() { return recoveryGameId; }

    @Override
    public void persistRecoverySettings(int gameId) {
        if (gameId <= 0 || recoverySettings == null) return;
        synchronized (database.lock()) {
            try (PreparedStatement statement = connection().prepareStatement(
                    "UPDATE game SET recover_settings=? WHERE id=?")) {
                statement.setQueryTimeout(30);
                statement.setString(1, recoverySettings.get());
                statement.setInt(2, gameId);
                statement.executeUpdate();
            } catch (RuntimeException | SQLException failure) {
                LOGGER.log(Level.SEVERE,
                        "Failed to persist neutral recovery settings", failure);
            }
        }
    }

    private static void ensureSchema(Connection connection) throws SQLException {
        boolean disputesTableExisted = tableExists(connection,
                "disputed_hands");
        boolean receiptNicksExisted = disputesTableExisted
                && columnExists(connection, "disputed_hands",
                        "receipt_nicks");
        boolean evidenceTextExisted = disputesTableExisted
                && columnExists(connection, "disputed_hands",
                        "evidence_text");
        boolean evidencePathExisted = disputesTableExisted
                && columnExists(connection, "disputed_hands",
                        "evidence_path");
        try (Statement statement = connection.createStatement()) {
            statement.setQueryTimeout(30);
            statement.execute("CREATE TABLE IF NOT EXISTS game(id INTEGER PRIMARY KEY, start INTEGER, end INTEGER, play_time INTEGER, server TEXT, players TEXT, buyin INTEGER, sb REAL, blinds_time INTEGER, rebuy INTEGER, last_deck TEXT, blinds_time_type INTEGER, ugi TEXT, local INTEGER NOT NULL DEFAULT 0, recover_settings TEXT, private INTEGER NOT NULL DEFAULT 0, imported INTEGER NOT NULL DEFAULT 0, imported_from TEXT, seats_verified INTEGER NOT NULL DEFAULT 0)");
            statement.execute("CREATE TABLE IF NOT EXISTS hand(id INTEGER PRIMARY KEY, id_game INTEGER, counter INTEGER, sbval REAL, blinds_double INTEGER, dealer TEXT, sb TEXT, bb TEXT, start INTEGER, end INTEGER, com_cards TEXT, preflop_players TEXT, flop_players TEXT, turn_players TEXT, river_players TEXT, pot REAL, hand_id_b64 TEXT, FOREIGN KEY(id_game) REFERENCES game(id) ON DELETE CASCADE)");
            statement.execute("CREATE TABLE IF NOT EXISTS action(id INTEGER PRIMARY KEY, id_hand INTEGER, player TEXT, counter INTEGER, round INTEGER, action INTEGER, bet REAL, conta_raise INTEGER, response_time INTEGER, record_b64 TEXT, sig_b64 TEXT, FOREIGN KEY(id_hand) REFERENCES hand(id) ON DELETE CASCADE)");
            statement.execute("CREATE TABLE IF NOT EXISTS showdown(id INTEGER PRIMARY KEY, id_hand INTEGER, player TEXT, hole_cards TEXT, hand_cards TEXT, hand_val INTEGER, winner INTEGER, pay REAL, profit REAL, FOREIGN KEY(id_hand) REFERENCES hand(id) ON DELETE CASCADE)");
            statement.execute("CREATE TABLE IF NOT EXISTS balance(id INTEGER PRIMARY KEY, id_hand INTEGER, player TEXT, stack REAL, buyin INTEGER, rebuy_count INTEGER NOT NULL DEFAULT 0, FOREIGN KEY(id_hand) REFERENCES hand(id) ON DELETE CASCADE)");
            statement.execute("CREATE TABLE IF NOT EXISTS showcards(id INTEGER PRIMARY KEY, id_hand INTEGER, player TEXT, parguela INTEGER, FOREIGN KEY(id_hand) REFERENCES hand(id) ON DELETE CASCADE)");
            statement.execute("CREATE TABLE IF NOT EXISTS permutationkey(id INTEGER PRIMARY KEY, hash TEXT, key TEXT)");
            statement.execute("CREATE TABLE IF NOT EXISTS hand_state(id_game INTEGER PRIMARY KEY, payload TEXT, FOREIGN KEY(id_game) REFERENCES game(id) ON DELETE CASCADE)");
            statement.execute("CREATE TABLE IF NOT EXISTS known_identities(nick TEXT PRIMARY KEY, pubkey BLOB NOT NULL, first_seen INTEGER NOT NULL, last_seen INTEGER NOT NULL, sessions_count INTEGER NOT NULL DEFAULT 0, verified_oob INTEGER NOT NULL DEFAULT 0)");
            statement.execute("CREATE TABLE IF NOT EXISTS disputed_hands(id INTEGER PRIMARY KEY, id_hand INTEGER NOT NULL, timestamp INTEGER NOT NULL, receipts BLOB NOT NULL, receipt_nicks TEXT NOT NULL DEFAULT '', local_h BLOB NOT NULL, reason TEXT, evidence_text TEXT NOT NULL DEFAULT '', evidence_path TEXT NOT NULL DEFAULT '', FOREIGN KEY(id_hand) REFERENCES hand(id) ON DELETE CASCADE)");
            statement.execute("CREATE INDEX IF NOT EXISTS idx_hand_game ON hand(id_game)");
            statement.execute("CREATE INDEX IF NOT EXISTS idx_action_hand ON action(id_hand)");
            statement.execute("CREATE INDEX IF NOT EXISTS idx_showdown_hand ON showdown(id_hand)");
            statement.execute("CREATE INDEX IF NOT EXISTS idx_balance_hand ON balance(id_hand)");
            statement.execute("CREATE INDEX IF NOT EXISTS idx_showcards_hand ON showcards(id_hand)");
            statement.execute("CREATE INDEX IF NOT EXISTS idx_action_round_action_player ON action(round, action, player, id_hand)");
            statement.execute("CREATE INDEX IF NOT EXISTS idx_action_player_hand ON action(player, id_hand)");
            statement.execute("CREATE INDEX IF NOT EXISTS idx_showdown_player_winner ON showdown(player, winner, id_hand)");
        }
        upgradeSwingHistory(connection);
        if (disputesTableExisted && !receiptNicksExisted) {
            try (Statement statement = connection.createStatement()) {
                statement.setQueryTimeout(30);
                statement.execute("ALTER TABLE disputed_hands ADD COLUMN receipt_nicks TEXT NOT NULL DEFAULT ''");
            }
        }
        if (disputesTableExisted && !evidenceTextExisted) {
            try (Statement statement = connection.createStatement()) {
                statement.setQueryTimeout(30);
                statement.execute("ALTER TABLE disputed_hands ADD COLUMN evidence_text TEXT NOT NULL DEFAULT ''");
            }
        }
        if (disputesTableExisted && !evidencePathExisted) {
            try (Statement statement = connection.createStatement()) {
                statement.setQueryTimeout(30);
                statement.execute("ALTER TABLE disputed_hands ADD COLUMN evidence_path TEXT NOT NULL DEFAULT ''");
            }
        }
        HandCreateTransaction.ensureUniqueBalanceRows(connection);
    }

    /** Also runs before lobby statistics or recovery can read an existing file. */
    public static void upgradeSwingHistory(Connection connection) throws SQLException {
        if (!tableExists(connection, "game")) return;
        try (Statement s = connection.createStatement()) {
            s.setQueryTimeout(30);
            s.execute("SAVEPOINT swing_history");
            try {
                boolean missingImport = !columnExists(connection, "game", "imported");
                boolean missingSeats = !columnExists(connection, "game", "seats_verified");
                addMissing(s, "game", "ugi TEXT", "local INTEGER NOT NULL DEFAULT 0",
                        "recover_settings TEXT", "private INTEGER NOT NULL DEFAULT 0",
                        "imported INTEGER NOT NULL DEFAULT 0", "imported_from TEXT",
                        "seats_verified INTEGER NOT NULL DEFAULT 0");
                addMissing(s, "hand", "hand_id_b64 TEXT");
                addMissing(s, "action", "record_b64 TEXT", "sig_b64 TEXT");
                addMissing(s, "balance", "rebuy_count INTEGER NOT NULL DEFAULT 0");
                // The old upgrade could persist seats_verified before failing on imported.
                if (missingImport) {
                    s.executeUpdate("UPDATE game SET imported=1 WHERE imported_from IS NOT NULL");
                }
                if ((missingSeats || missingImport) && tableExists(connection, "hand")) {
                    s.executeUpdate("UPDATE game SET seats_verified=1 "
                            + "WHERE COALESCE(imported,0)=0 AND "
                            + "EXISTS(SELECT 1 FROM hand WHERE hand.id_game=game.id)");
                }
            } catch (SQLException failure) {
                s.execute("ROLLBACK TO swing_history");
                throw failure;
            } finally {
                s.execute("RELEASE swing_history");
            }
        }
    }

    private static void addMissing(Statement s, String table, String... definitions) throws SQLException {
        java.util.Set<String> columns = new java.util.TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        try (ResultSet rs = s.executeQuery("PRAGMA table_info(" + table + ")")) {
            while (rs.next()) columns.add(rs.getString("name"));
        }
        if (columns.isEmpty()) return;
        for (String definition : definitions) {
            if (!columns.contains(definition.substring(0, definition.indexOf(' ')))) {
                s.execute("ALTER TABLE " + table + " ADD COLUMN " + definition);
            }
        }
    }

    private static boolean tableExists(Connection connection, String table)
            throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT 1 FROM sqlite_master WHERE type='table' AND name=?")) {
            statement.setQueryTimeout(30);
            statement.setString(1, table);
            try (ResultSet rs = statement.executeQuery()) {
                return rs.next();
            }
        }
    }

    private static boolean columnExists(Connection connection, String table,
            String column) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.setQueryTimeout(30);
            try (ResultSet rs = statement.executeQuery("PRAGMA table_info(" + table + ")")) {
                while (rs.next()) {
                    if (column.equalsIgnoreCase(rs.getString("name"))) {
                        return true;
                    }
                }
                return false;
            }
        }
    }
}
