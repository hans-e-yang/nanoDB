package org.nanodb.demo;

import org.nanodb.internal.condition.ComparisonOperation;
import org.nanodb.internal.condition.Condition;
import org.nanodb.orm.BaseModel;
import org.nanodb.orm.NanoDb;
import org.nanodb.orm.Table;
import org.nanodb.orm.annotations.PrimaryKey;

/**
 * Minimal ORM example: one model, one table, insert + select.
 *
 * Run from the project root:
 *   mvn compile
 *   java -cp target/classes org.nanodb.demo.OrmDemo [dbfile]
 *
 * See ORM_USER_GUIDE.md for conditions, updates, deletes and nested models.
 */
public class OrmDemo {

    public static class User extends BaseModel {
        @PrimaryKey
        private int id;
        private String name;

        public User() {} // required by the ORM

        public User(int id, String name) {
            this.id = id;
            this.name = name;
        }

        public int getId() { return id; }
        public void setId(int id) { this.id = id; }
        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
    }

    /** Table names come from the field names, so this creates a "users" table. */
    public static class DemoDb extends NanoDb {
        public Table<User> users;

        public DemoDb(String filename) throws Exception {
            super(filename);
        }
    }

    public static void main(String[] args) throws Exception {
        String filename = args.length > 0 ? args[0] : "demo.db";
        try (DemoDb db = new DemoDb(filename)) {
            db.users.clear(); // keeps runs repeatable
            db.users.insert(new User(1, "Alice"));
            db.users.insert(new User(2, "Bob"));
            db.users.insert(new User(3, "Bob"));

            Condition condition = Condition.gte("id", 2);
            for (User user : db.users.select(condition)) {
                System.out.println(user.getId() + " " + user.getName());
            }
        }
    }
}
