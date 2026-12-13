import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.*;
import java.util.*;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/** JDBC helper: connection, schema creation/migration, seed data, password hashing and query utilities. */
public class Db {
    static String env(String k, String d) { String v = System.getenv(k); return v == null ? d : v; }

    // Set DB_URL / DB_USER / DB_PASS as environment variables, or edit the defaults below for local use.
    static final String URL = env("DB_URL", "jdbc:mysql://localhost:3306/canteen_db?createDatabaseIfNotExist=true&useSSL=false&allowPublicKeyRetrieval=true");
    static final String USER = env("DB_USER", "root");
    static final String PASS = env("DB_PASS","Palak##285");

    static Connection conn() throws SQLException { return DriverManager.getConnection(URL, USER, PASS); }

    /* ---------- password hashing: PBKDF2 with a random salt per user (legacy SHA-256 still verifies) ---------- */
    static final SecureRandom RND = new SecureRandom();
    static final HexFormat HEX = HexFormat.of();

    static String pbkdf2(String pw, byte[] salt) {
        try {
            var spec = new PBEKeySpec(pw.toCharArray(), salt, 120000, 256);
            return HEX.formatHex(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded());
        } catch (Exception e) { throw new RuntimeException(e); }
    }
    static String hash(String pw) {
        byte[] salt = new byte[16]; RND.nextBytes(salt);
        return "pbkdf2$" + HEX.formatHex(salt) + "$" + pbkdf2(pw, salt);
    }
    static String legacyHash(String pw) {
        try { return HEX.formatHex(MessageDigest.getInstance("SHA-256").digest(("canteen:" + pw).getBytes())); }
        catch (Exception e) { throw new RuntimeException(e); }
    }
    static boolean verify(String pw, String stored) {
        if (stored == null) return false;
        if (stored.startsWith("pbkdf2$")) {
            String[] p = stored.split("\\$");
            return p.length == 3 && MessageDigest.isEqual(pbkdf2(pw, HEX.parseHex(p[1])).getBytes(), p[2].getBytes());
        }
        return legacyHash(pw).equals(stored);
    }

    /* ---------- query helpers ---------- */
    static Map<String, Object> row(ResultSet rs) throws SQLException {
        var md = rs.getMetaData(); Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 1; i <= md.getColumnCount(); i++) {
            Object v = rs.getObject(i);
            if (v instanceof Timestamp t) v = t.toInstant().toString();
            m.put(md.getColumnLabel(i), v);
        }
        return m;
    }
    static List<Map<String, Object>> query(Connection c, String sql, Object... p) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            for (int i = 0; i < p.length; i++) ps.setObject(i + 1, p[i]);
            try (ResultSet rs = ps.executeQuery()) { List<Map<String, Object>> l = new ArrayList<>(); while (rs.next()) l.add(row(rs)); return l; }
        }
    }
    static int update(Connection c, String sql, Object... p) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            for (int i = 0; i < p.length; i++) ps.setObject(i + 1, p[i]);
            return ps.executeUpdate();
        }
    }
    /** Adds a column if it does not exist yet (lets old databases upgrade automatically). Returns true if added. */
    static boolean addColumn(Connection c, String table, String col, String def) throws SQLException {
        try (Statement s = c.createStatement()) { s.execute("ALTER TABLE " + table + " ADD COLUMN " + col + " " + def); return true; }
        catch (SQLException e) { if (e.getErrorCode() == 1060) return false; throw e; }
    }

    /** Creates / upgrades tables and seeds the menu + a default staff account. */
    static void init() throws SQLException {
        try (Connection c = conn(); Statement s = c.createStatement()) {
            s.execute("CREATE TABLE IF NOT EXISTS users(id INT AUTO_INCREMENT PRIMARY KEY, name VARCHAR(80) NOT NULL, email VARCHAR(120) NOT NULL UNIQUE, password_hash VARCHAR(255) NOT NULL, role VARCHAR(10) NOT NULL DEFAULT 'STUDENT')");
            s.execute("ALTER TABLE users MODIFY password_hash VARCHAR(255) NOT NULL");
            s.execute("CREATE TABLE IF NOT EXISTS menu_items(id INT AUTO_INCREMENT PRIMARY KEY, name VARCHAR(80) NOT NULL, category VARCHAR(30) NOT NULL, price DECIMAL(8,2) NOT NULL, emoji VARCHAR(8), available BOOLEAN NOT NULL DEFAULT TRUE)");
            s.execute("CREATE TABLE IF NOT EXISTS orders(id INT AUTO_INCREMENT PRIMARY KEY, token VARCHAR(10) NOT NULL, user_id INT NOT NULL, total DECIMAL(8,2) NOT NULL, status VARCHAR(15) NOT NULL DEFAULT 'PLACED', created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, FOREIGN KEY(user_id) REFERENCES users(id))");
            s.execute("CREATE TABLE IF NOT EXISTS order_items(id INT AUTO_INCREMENT PRIMARY KEY, order_id INT NOT NULL, item_id INT NOT NULL, qty INT NOT NULL, price DECIMAL(8,2) NOT NULL, FOREIGN KEY(order_id) REFERENCES orders(id), FOREIGN KEY(item_id) REFERENCES menu_items(id))");
            s.execute("CREATE TABLE IF NOT EXISTS feedback(id INT AUTO_INCREMENT PRIMARY KEY, order_id INT NOT NULL UNIQUE, user_id INT NOT NULL, rating INT NOT NULL, comment VARCHAR(300), created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, FOREIGN KEY(order_id) REFERENCES orders(id), FOREIGN KEY(user_id) REFERENCES users(id))");

            boolean prepAdded = addColumn(c, "menu_items", "prep_minutes", "INT NOT NULL DEFAULT 10");
            addColumn(c, "orders", "payment_method", "VARCHAR(20) NOT NULL DEFAULT 'CASH'");
            addColumn(c, "orders", "payment_status", "VARCHAR(20) NOT NULL DEFAULT 'PENDING'");
            addColumn(c, "orders", "txn_id", "VARCHAR(40) NULL");
            addColumn(c, "orders", "preparing_at", "TIMESTAMP NULL DEFAULT NULL");

            Object[][] m = {
                {"Masala Dosa", "Breakfast", 50, 12}, {"Idli Sambar (3 pcs)", "Breakfast", 35, 8}, {"Poha", "Breakfast", 25, 6},
                {"Veg Burger", "Snacks", 45, 10}, {"Samosa (2 pcs)", "Snacks", 20, 5}, {"French Fries", "Snacks", 40, 8}, {"Veg Sandwich", "Snacks", 35, 7},
                {"Veg Thali", "Meals", 90, 15}, {"Paneer Wrap", "Meals", 70, 12}, {"Veg Fried Rice", "Meals", 65, 12},
                {"Masala Chai", "Beverages", 12, 3}, {"Cold Coffee", "Beverages", 40, 4}, {"Fresh Lime Soda", "Beverages", 25, 3}
            };
            if (query(c, "SELECT id FROM menu_items LIMIT 1").isEmpty()) {
                for (Object[] r : m) update(c, "INSERT INTO menu_items(name,category,price,prep_minutes) VALUES(?,?,?,?)", r[0], r[1], r[2], r[3]);
            } else if (prepAdded) {
                for (Object[] r : m) update(c, "UPDATE menu_items SET prep_minutes=? WHERE name=?", r[3], r[0]);
            }
            if (query(c, "SELECT id FROM users WHERE role='STAFF' LIMIT 1").isEmpty())
                update(c, "INSERT INTO users(name,email,password_hash,role) VALUES('Canteen Staff','staff@canteen.com',?,'STAFF')", hash("staff123"));
        }
    }
}
