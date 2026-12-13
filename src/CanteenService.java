import java.math.BigDecimal;
import java.security.SecureRandom;
import java.sql.*;
import java.time.LocalDate;
import java.util.*;
import java.util.regex.Pattern;

/** Business logic: users, menu management, payments, order processing, tokens, ETA, queue, feedback and reports. */
public class CanteenService {
    static final List<String> STATUSES = List.of("PLACED", "PREPARING", "READY", "COMPLETED", "CANCELLED");
    static final Set<String> UPI_METHODS = Set.of("GPAY", "PHONEPE", "PAYTM", "BHIM", "UPI");
    static final Set<String> PAY_METHODS = Set.of("GPAY", "PHONEPE", "PAYTM", "BHIM", "UPI", "CASH");
    static final Pattern VPA = Pattern.compile("^[a-zA-Z0-9._-]{2,}@[a-zA-Z]{2,}$");
    static final SecureRandom RND = new SecureRandom();
    static final int KITCHEN_STATIONS = 2; // orders the kitchen can prepare in parallel (used for ETA)
    static final String CANCEL_SET = "status='CANCELLED', payment_status=CASE WHEN payment_status='PAID' THEN 'REFUNDED' ELSE payment_status END";

    /* ---------------- users ---------------- */
    public Map<String, Object> register(String name, String email, String pw) throws SQLException {
        if (name.isBlank() || !email.contains("@") || pw.length() < 4) throw new ApiException(400, "Enter a name, valid email and a password of 4+ characters");
        try (Connection c = Db.conn()) {
            try { Db.update(c, "INSERT INTO users(name,email,password_hash) VALUES(?,?,?)", name.trim(), email.trim().toLowerCase(), Db.hash(pw)); }
            catch (SQLIntegrityConstraintViolationException e) { throw new ApiException(409, "Email is already registered"); }
            return login(email, pw);
        }
    }

    public Map<String, Object> login(String email, String pw) throws SQLException {
        try (Connection c = Db.conn()) {
            var r = Db.query(c, "SELECT id,name,role,password_hash FROM users WHERE email=?", email.trim().toLowerCase());
            if (r.isEmpty() || !Db.verify(pw, (String) r.get(0).get("password_hash"))) throw new ApiException(401, "Invalid email or password");
            var u = r.get(0); String h = (String) u.remove("password_hash");
            if (!h.startsWith("pbkdf2$")) Db.update(c, "UPDATE users SET password_hash=? WHERE id=?", Db.hash(pw), u.get("id")); // upgrade old hashes
            return u;
        }
    }

    /* ---------------- menu ---------------- */
    public List<Map<String, Object>> menu() throws SQLException {
        try (Connection c = Db.conn()) {
            return Db.query(c, "SELECT id,name,category,price,available,prep_minutes FROM menu_items ORDER BY FIELD(category,'Breakfast','Snacks','Meals','Beverages')=0, FIELD(category,'Breakfast','Snacks','Meals','Beverages'), category, id");
        }
    }
    public void toggleItem(int id) throws SQLException {
        try (Connection c = Db.conn()) { Db.update(c, "UPDATE menu_items SET available = NOT available WHERE id=?", id); }
    }
    public void saveItem(Integer id, String name, String category, String price, int prep) throws SQLException {
        BigDecimal p;
        try { p = new BigDecimal(price); } catch (Exception e) { throw new ApiException(400, "Enter a valid price"); }
        if (name.isBlank() || category.isBlank() || p.signum() <= 0 || prep < 1 || prep > 120) throw new ApiException(400, "Name, category, price (> 0) and prep time (1-120 min) are required");
        try (Connection c = Db.conn()) {
            if (id == null) Db.update(c, "INSERT INTO menu_items(name,category,price,prep_minutes) VALUES(?,?,?,?)", name.trim(), category.trim(), p, prep);
            else Db.update(c, "UPDATE menu_items SET name=?,category=?,price=?,prep_minutes=? WHERE id=?", name.trim(), category.trim(), p, prep, id);
        }
    }
    /** Deletes an item; if past orders use it, it is hidden (sold out) instead so history stays intact. */
    public String deleteItem(int id) throws SQLException {
        try (Connection c = Db.conn()) {
            try { Db.update(c, "DELETE FROM menu_items WHERE id=?", id); return "deleted"; }
            catch (SQLIntegrityConstraintViolationException e) { Db.update(c, "UPDATE menu_items SET available=FALSE WHERE id=?", id); return "hidden"; }
        }
    }

    /* ---------------- orders ---------------- */
    private static boolean truthy(Object v) { return Boolean.TRUE.equals(v) || (v instanceof Number n && n.intValue() == 1); }

    /** Validates items, prices them on the server, takes (demo) payment info, generates a token and stores the order in one transaction. */
    public synchronized Map<String, Object> placeOrder(int userId, List<Object> items, String method, String upiId) throws SQLException {
        if (items == null || items.isEmpty()) throw new ApiException(400, "Your cart is empty");
        if (!PAY_METHODS.contains(method)) throw new ApiException(400, "Choose a payment method");
        boolean online = !method.equals("CASH");
        if (UPI_METHODS.contains(method) && !VPA.matcher(upiId).matches()) throw new ApiException(400, "Enter a valid UPI ID, for example name@bank");
        try (Connection c = Db.conn()) {
            c.setAutoCommit(false);
            try {
                BigDecimal total = BigDecimal.ZERO; List<Object[]> lines = new ArrayList<>();
                for (Object o : items) {
                    Map<?, ?> m = (Map<?, ?>) o; int id = ((Number) m.get("id")).intValue();
                    int qty = Math.max(1, Math.min(10, ((Number) m.get("qty")).intValue()));
                    var r = Db.query(c, "SELECT name,price,available FROM menu_items WHERE id=?", id);
                    if (r.isEmpty()) throw new ApiException(400, "Item not found");
                    if (!truthy(r.get(0).get("available"))) throw new ApiException(400, r.get(0).get("name") + " is sold out");
                    BigDecimal price = (BigDecimal) r.get(0).get("price");
                    total = total.add(price.multiply(BigDecimal.valueOf(qty)));
                    lines.add(new Object[]{id, qty, price});
                }
                long n = ((Number) Db.query(c, "SELECT COUNT(*) AS n FROM orders").get(0).get("n")).longValue();
                String token = String.format("T%03d", n + 1);
                String txn = online ? "TXN" + (1000000000L + (long) (RND.nextDouble() * 8999999999L)) : null;
                String payStatus = online ? "PAID" : "PENDING";
                int orderId;
                try (PreparedStatement ps = c.prepareStatement("INSERT INTO orders(token,user_id,total,payment_method,payment_status,txn_id) VALUES(?,?,?,?,?,?)", Statement.RETURN_GENERATED_KEYS)) {
                    ps.setString(1, token); ps.setInt(2, userId); ps.setBigDecimal(3, total);
                    ps.setString(4, method); ps.setString(5, payStatus); ps.setString(6, txn); ps.executeUpdate();
                    try (ResultSet k = ps.getGeneratedKeys()) { k.next(); orderId = k.getInt(1); }
                }
                for (Object[] l : lines) Db.update(c, "INSERT INTO order_items(order_id,item_id,qty,price) VALUES(?,?,?,?)", orderId, l[0], l[1], l[2]);
                c.commit();
                Map<String, Object> res = new LinkedHashMap<>();
                res.put("id", orderId); res.put("token", token); res.put("total", total); res.put("ahead", ahead(c, orderId));
                res.put("eta", eta(c, orderId, "PLACED")); res.put("payment_method", method); res.put("payment_status", payStatus); res.put("txn_id", txn);
                return res;
            } catch (Exception e) { c.rollback(); throw e; }
        }
    }

    private long ahead(Connection c, int orderId) throws SQLException {
        return ((Number) Db.query(c, "SELECT COUNT(*) AS n FROM orders WHERE status IN ('PLACED','PREPARING') AND id<?", orderId).get(0).get("n")).longValue();
    }

    /** Estimated minutes until the order is ready, from the preparation time of its items and the orders ahead of it. */
    private int eta(Connection c, int orderId, String status) throws SQLException {
        int own = ((Number) Db.query(c, "SELECT COALESCE(MAX(m.prep_minutes),10) AS n FROM order_items oi JOIN menu_items m ON m.id=oi.item_id WHERE oi.order_id=?", orderId).get(0).get("n")).intValue();
        if (status.equals("PREPARING")) {
            int elapsed = ((Number) Db.query(c, "SELECT COALESCE(TIMESTAMPDIFF(MINUTE,preparing_at,NOW()),0) AS n FROM orders WHERE id=?", orderId).get(0).get("n")).intValue();
            return Math.max(1, own - elapsed);
        }
        double aheadSum = ((Number) Db.query(c, "SELECT COALESCE(SUM(t.mx),0) AS n FROM (SELECT MAX(m.prep_minutes) AS mx FROM orders o JOIN order_items oi ON oi.order_id=o.id JOIN menu_items m ON m.id=oi.item_id WHERE o.status IN ('PLACED','PREPARING') AND o.id<? GROUP BY o.id) t", orderId).get(0).get("n")).doubleValue();
        return (int) Math.ceil(aheadSum / KITCHEN_STATIONS) + own;
    }

    private void attachItems(Connection c, List<Map<String, Object>> orders) throws SQLException {
        for (var o : orders)
            o.put("items", Db.query(c, "SELECT oi.item_id,m.name,oi.qty,oi.price FROM order_items oi JOIN menu_items m ON m.id=oi.item_id WHERE oi.order_id=?", o.get("id")));
    }

    public List<Map<String, Object>> myOrders(int userId) throws SQLException {
        try (Connection c = Db.conn()) {
            var list = Db.query(c, "SELECT o.id,o.token,o.total,o.status,o.created_at,o.payment_method,o.payment_status,o.txn_id,f.rating FROM orders o LEFT JOIN feedback f ON f.order_id=o.id WHERE o.user_id=? ORDER BY o.id DESC", userId);
            attachItems(c, list);
            for (var o : list) {
                String st = (String) o.get("status"); int id = ((Number) o.get("id")).intValue();
                boolean active = st.equals("PLACED") || st.equals("PREPARING");
                o.put("ahead", active ? ahead(c, id) : 0);
                o.put("eta", active ? eta(c, id, st) : 0);
            }
            return list;
        }
    }

    public void cancel(int userId, int orderId) throws SQLException {
        try (Connection c = Db.conn()) {
            if (Db.update(c, "UPDATE orders SET " + CANCEL_SET + " WHERE id=? AND user_id=? AND status='PLACED'", orderId, userId) == 0)
                throw new ApiException(400, "Only orders that are not yet being prepared can be cancelled");
        }
    }

    public void feedback(int userId, int orderId, int rating, String comment) throws SQLException {
        if (rating < 1 || rating > 5) throw new ApiException(400, "Choose a rating from 1 to 5");
        try (Connection c = Db.conn()) {
            if (Db.query(c, "SELECT id FROM orders WHERE id=? AND user_id=? AND status='COMPLETED'", orderId, userId).isEmpty())
                throw new ApiException(400, "You can rate only your completed orders");
            try { Db.update(c, "INSERT INTO feedback(order_id,user_id,rating,comment) VALUES(?,?,?,?)", orderId, userId, rating, comment.length() > 300 ? comment.substring(0, 300) : comment.trim()); }
            catch (SQLIntegrityConstraintViolationException e) { throw new ApiException(409, "You already rated this order"); }
        }
    }

    /* ---------------- staff ---------------- */
    public Map<String, Object> queue() throws SQLException {
        try (Connection c = Db.conn()) {
            var list = Db.query(c, "SELECT o.id,o.token,o.total,o.status,o.created_at,o.payment_method,o.payment_status,u.name AS student FROM orders o JOIN users u ON u.id=o.user_id WHERE o.status IN ('PLACED','PREPARING','READY') ORDER BY o.id");
            attachItems(c, list);
            var st = Db.query(c, "SELECT COUNT(*) AS orders, COALESCE(SUM(CASE WHEN status<>'CANCELLED' THEN total END),0) AS revenue, COALESCE(SUM(status='COMPLETED'),0) AS done FROM orders WHERE DATE(created_at)=CURDATE()").get(0);
            st.put("rating", Db.query(c, "SELECT COALESCE(ROUND(AVG(rating),1),0) AS a FROM feedback").get(0).get("a"));
            Map<String, Object> res = new LinkedHashMap<>(); res.put("orders", list); res.put("stats", st);
            return res;
        }
    }

    public void setStatus(int orderId, String status) throws SQLException {
        if (!STATUSES.contains(status)) throw new ApiException(400, "Invalid status");
        try (Connection c = Db.conn()) {
            String open = " WHERE id=? AND status NOT IN ('COMPLETED','CANCELLED')";
            switch (status) {
                case "PREPARING" -> Db.update(c, "UPDATE orders SET status='PREPARING', preparing_at=NOW()" + open, orderId);
                case "COMPLETED" -> Db.update(c, "UPDATE orders SET status='COMPLETED', payment_status='PAID'" + open, orderId); // cash is collected at hand-over
                case "CANCELLED" -> Db.update(c, "UPDATE orders SET " + CANCEL_SET + open, orderId);
                default -> Db.update(c, "UPDATE orders SET status=?" + open, status, orderId);
            }
        }
    }

    public Map<String, Object> report() throws SQLException {
        try (Connection c = Db.conn()) {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("today", Db.query(c, "SELECT COUNT(*) AS orders, COALESCE(SUM(total),0) AS revenue, COALESCE(ROUND(AVG(total),0),0) AS avg_order FROM orders WHERE status<>'CANCELLED' AND DATE(created_at)=CURDATE()").get(0));
            r.put("overall", Db.query(c, "SELECT COUNT(*) AS orders, COALESCE(SUM(total),0) AS revenue FROM orders WHERE status<>'CANCELLED'").get(0));
            Map<String, Object> byDay = new HashMap<>();
            for (var d : Db.query(c, "SELECT DATE_FORMAT(created_at,'%Y-%m-%d') AS d, COUNT(*) AS n, COALESCE(SUM(total),0) AS rev FROM orders WHERE status<>'CANCELLED' AND created_at >= DATE_SUB(CURDATE(), INTERVAL 6 DAY) GROUP BY DATE_FORMAT(created_at,'%Y-%m-%d')")) byDay.put((String) d.get("d"), d);
            List<Object> days = new ArrayList<>();
            for (int i = 6; i >= 0; i--) {
                String d = LocalDate.now().minusDays(i).toString();
                Map<String, Object> row = new LinkedHashMap<>(); row.put("d", d);
                var v = (Map<?, ?>) byDay.get(d);
                row.put("n", v == null ? 0 : v.get("n")); row.put("rev", v == null ? 0 : v.get("rev")); days.add(row);
            }
            r.put("days", days);
            r.put("top", Db.query(c, "SELECT m.name, SUM(oi.qty) AS qty, SUM(oi.qty*oi.price) AS revenue FROM order_items oi JOIN orders o ON o.id=oi.order_id JOIN menu_items m ON m.id=oi.item_id WHERE o.status<>'CANCELLED' GROUP BY m.id, m.name ORDER BY qty DESC LIMIT 5"));
            r.put("payments", Db.query(c, "SELECT payment_method AS method, COUNT(*) AS n, SUM(total) AS amount FROM orders WHERE status<>'CANCELLED' GROUP BY payment_method ORDER BY n DESC"));
            r.put("rating", Db.query(c, "SELECT COALESCE(ROUND(AVG(rating),1),0) AS avg, COUNT(*) AS n FROM feedback").get(0));
            r.put("reviews", Db.query(c, "SELECT f.rating, f.comment, u.name, o.token FROM feedback f JOIN users u ON u.id=f.user_id JOIN orders o ON o.id=f.order_id ORDER BY f.id DESC LIMIT 5"));
            return r;
        }
    }
}
