# NanoDB

An embedded database written in Java. Rows are fixed-size structs;
tables use a B+tree when a primary key is declared, and a differential WAL plus
a doublewrite journal make page writes crash-safe.

## Highlights

- **B+tree tables** — in-place inserts, node splits, ordered scans, and key-range pruning.
- **Differential WAL** — each commit logs only the byte ranges that changed.
- **Transactions** — every operation is transactional; group writes atomically with `transaction` / `runTransaction`.
- **Crash recovery** — a forced doublewrite journal and idempotent WAL replay.
- **Embedded by design** — runs inside your JVM and stores data in local files, with no server process.
- **Two interfaces** — a SQL-like CLI and a reflection-based ORM, both built on the embedded Java API.

## Requirements

- JDK 21+
- Maven 3.6+

## Quick Start

NanoDB is an embedded database, so the backend runs in your process. The CLI and
ORM are the two shipped interfaces; the backend Java API is also available directly.

### CLI (Command-Line Interface)

Execute SQL-like commands interactively:

```bash
java -jar target/nanodb-cli.jar

# Example commands
nanodb> CREATE TABLE users (id INT, name VARCHAR(50), age INT)

nanodb> INSERT INTO users (id, name, age) VALUES (1, 'Alice', 25)

nanodb> SELECT * FROM users WHERE age > 18

nanodb> UPDATE users SET age = 26 WHERE id = 1

nanodb> DELETE FROM users WHERE age < 18
```

**For detailed CLI usage, see [CLI_USER_GUIDE.md](CLI_USER_GUIDE.md)**

### Direct Java API (Embedded)

Because NanoDB is embedded, the backend API runs in the same JVM as your
application. This is the layer the CLI and ORM build on, not a wrapper around
another database. Use it directly when you want rows as `Map<String, Object>`:

```java
import org.nanodb.internal.condition.ComparisonOperation;
import org.nanodb.internal.condition.Condition;
import org.nanodb.internal.db.Database;
import org.nanodb.internal.db.Db;
import org.nanodb.internal.pager.v2.api.Pager;
import org.nanodb.internal.pager.v2.io.PageIO;
import org.nanodb.internal.primitives.Int32Type;
import org.nanodb.internal.primitives.StructType;
import org.nanodb.internal.primitives.VarCharType;
import org.nanodb.utils.Pair;

import java.util.List;
import java.util.Map;

public class EmbeddedExample {
    public static void main(String[] args) throws Exception {
        try (Pager pager = new PageIO("myapp.db", 4096)) {
            Db db = new Database(pager);

            StructType schema = new StructType(List.of(
                    new Pair<>("id", new Int32Type()),
                    new Pair<>("name", new VarCharType(50)),
                    new Pair<>("age", new Int32Type())
            ));

            if (db.tableExists("users")) db.dropTable("users");
            db.createTable("users", schema, "id");

            db.getTable("users").insert(Map.of("id", 1, "name", "Alice", "age", 25));

            Condition.Comparison condition =
                    new Condition.Comparison("age", ComparisonOperation.GREATER_THAN, 18);
            List<Map<String, Object>> rows = db.getTable("users").select(condition);
            System.out.println(rows);
        }
    }
}
```

### ORM (Object-Relational Mapping)

Use type-safe Java objects for database operations:

```java
import org.nanodb.orm.*;
import org.nanodb.orm.annotations.PrimaryKey;
import org.nanodb.internal.condition.*;

// Define your model
public class User extends BaseModel {
    @PrimaryKey
    private int id;
    private String name;
    private int age;

    public User() {}

    public User(int id, String name, int age) {
        this.id = id;
        this.name = name;
        this.age = age;
    }

    // Getters
    public int getId() { return id; }
    public String getName() { return name; }
    public int getAge() { return age; }

    // Setters
    public void setId(int id) { this.id = id; }
    public void setName(String name) { this.name = name; }
    public void setAge(int age) { this.age = age; }
}

// Create database
public class MyDatabase extends NanoDb {
    public Table<User> users;

    public MyDatabase(String filename) throws IOException, IllegalAccessException {
        super(filename);
    }
}

// Use it
try (MyDatabase db = new MyDatabase("myapp.db")) {
    // Insert
    db.users.insert(new User(1, "Alice", 25));

    // Select
    Condition.Comparison condition =
        new Condition.Comparison("age", ComparisonOperation.GREATER_THAN, 18);
    List<User> adults = db.users.select(condition);

    // Update
    db.users.update(
        new Condition.Comparison("id", ComparisonOperation.EQUAL, 1),
        user -> { user.setAge(26); return user; }
    );

    // Delete
    db.users.delete(new Condition.Comparison("age", ComparisonOperation.LESS_THAN, 18));

    // Group writes atomically: any exception rolls the whole block back
    db.runTransaction(tx -> {
        db.users.insert(new User(2, "Bob", 30));
        db.users.update(
            new Condition.Comparison("id", ComparisonOperation.EQUAL, 2),
            user -> { user.setAge(31); return user; }
        );
    });
}
```

Every single `Table` operation is already transactional. Use `db.transaction(...)` / `db.runTransaction(...)` only when several operations must commit or roll back together.

> **Concurrency:** NanoDB is single-reader/single-writer. Reads and writes are fully serialized, and it is single-thread only — a `NanoDb` instance is not thread-safe and must not be shared across threads.

**For detailed ORM usage, see [ORM_USER_GUIDE.md](ORM_USER_GUIDE.md)**

**Runnable example:** [src/main/java/org/nanodb/demo/OrmDemo.java](src/main/java/org/nanodb/demo/OrmDemo.java) — `mvn compile && java -cp target/classes org.nanodb.demo.OrmDemo`

### Building from Source

See [COMPILATION_GUIDE.md](COMPILATION_GUIDE.md) for instructions on building the CLI and ORM JARs. Run the test suite with `mvn test`.

---

## Architecture

NanoDB is an embedded database, so the backend runs in-process:

- **Pager** — fixed-size pages, allocation, differential WAL, doublewrite, recovery.
- **Tables** — B+tree tables when a primary key exists, heap tables otherwise.
- **Database** — catalog, table lifecycle, schema serialization.
- **Interfaces** — a SQL-like CLI and a reflection-based ORM, both on top of the direct Java API.

See [ARCHITECTURE.md](ARCHITECTURE.md) for the tree diagram, node layouts, cursor design, and crash-recovery path.

### Documentation

- [ARCHITECTURE.md](ARCHITECTURE.md) — storage engine and table design
- [CLI_USER_GUIDE.md](CLI_USER_GUIDE.md) — command syntax and examples
- [ORM_USER_GUIDE.md](ORM_USER_GUIDE.md) — model definitions and operations
- [COMPILATION_GUIDE.md](COMPILATION_GUIDE.md) — building the JARs

### Acknowledgements

- Structure inspired by <https://cstack.github.io/db_tutorial/>
