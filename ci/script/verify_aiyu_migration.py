"""Verify the actual 40 -> 41 Room migration with synthetic rows in host SQLite."""
import json
import pathlib
import re
import sqlite3
from contextlib import closing


repo = pathlib.Path(__file__).resolve().parents[2]
sources = repo / "app/src/main/java/com/ai/assistance/operit/data/db"
schemas = repo / "app/schemas/com.ai.assistance.operit.data.db.AppDatabase"


def database(version):
    schema = json.loads((schemas / f"{version}.json").read_text(encoding="utf-8"))["database"]
    connection = sqlite3.connect(":memory:")
    connection.execute("PRAGMA foreign_keys=ON")
    for table in schema["entities"]:
        name = table["tableName"]
        for item in [table, *table.get("indices", [])]:
            connection.execute(item["createSql"].replace("$" + "{TABLE_NAME}", name))
    return connection


def shape(db):
    tables = db.execute("SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%'")
    result = {}
    for (table,) in tables:
        columns = sorted(row[1:] for row in db.execute(f"PRAGMA table_info('{table}')"))
        keys = {}
        for group, *parts in db.execute(f"PRAGMA foreign_key_list('{table}')"):
            keys.setdefault(group, []).append(tuple(parts))
        indices = {}
        for _, name, unique, origin, partial in db.execute(f"PRAGMA index_list('{table}')"):
            if origin == "c":
                fields = [row[2:] for row in db.execute(f"PRAGMA index_xinfo('{name}')") if row[5]]
                indices[name] = (unique, partial, fields)
        result[table] = (columns, sorted(keys.values()), indices)
    return result


def execute_migration(db):
    command = re.compile(r'db\.execSQL\((?:"""(.*?)"""\.trimIndent\(\)|"([^"\n]+)")\)', re.S)
    for name, anchor in [
        ("MomentInteractionMigration.kt", "fun migrateMomentInteractions("),
        ("ChatEvents.kt", "fun migrateChatEvents("),
        ("AiyuImport.kt", "object AiyuMigration "),
    ]:
        source = (sources / name).read_text(encoding="utf-8")
        body = source.split(anchor, 1)[1].split("\n}", 1)[0]
        statements = command.findall(body)
        assert statements and len(statements) == body.count("db.execSQL("), name
        for multiline, single in statements:
            db.execute(multiline if multiline else single)


def check_statistics(db):
    source = (sources / "ChatStatisticsDao.kt").read_text(encoding="utf-8")
    queries = {name: sql for sql, name in re.findall(
        r'@Query\("""(.*?)"""\)\s+suspend fun (\w+)\(', source, re.S
    )}
    params = dict(roleId="r", spaceId="s", chatId="c", whitespace=" \r\n\t")
    db.row_factory = sqlite3.Row
    try:
        header = db.execute(queries["header"], params).fetchone()
        assert header["firstKind"] == "user" and header["firstAt"] == 10
        message = db.execute(queries["daily"], params).fetchone()
        assert message["userCount"] == 1 and message["assistantCount"] == 0
        assert message["pictureMarkers"] == message["calls"] == 0
        events = db.execute(queries["events"], params).fetchone()
        assert events["userCount"] == events["assistantCount"] == 0
        assert events["pictureMarkers"] == events["calls"] == 1
        for sql in queries.values():
            assert not db.execute(sql, dict(params, spaceId="other")).fetchall()
    finally:
        db.row_factory = None


def verify(db, clean):
    with db:
        db.execute("INSERT INTO roles(id,name,prompt,version,spaceId) VALUES ('r','云','人设',1,'s')")
        db.execute("INSERT INTO chats(id,roleId,configId,title,createdAt) VALUES ('c','r','cfg','私聊',0)")
        db.execute("INSERT INTO messages(id,chatId,requestId,kind,content,state,createdAt,errorCode,firstTokenMs,elapsedMs) "
                   "VALUES ('m','c','req','user','你好','COMPLETE',10,'',0,0)")
        db.execute("INSERT INTO role_moments VALUES ('post','r','s','user','记录',1,11)")
        db.execute("INSERT INTO role_moment_comments VALUES ('comment','post','原评论',12)")
        execute_migration(db)
    actual, expected = shape(db), shape(clean)
    assert actual == expected, [name for name in actual.keys() | expected.keys()
                                if actual.get(name) != expected.get(name)]
    assert db.execute("SELECT privateContextJson FROM chats").fetchall() == [("",)]
    assert db.execute("SELECT content FROM messages").fetchall() == [("你好",)]
    assert db.execute("SELECT liked FROM role_moments").fetchall() == [(1,)]
    assert db.execute("SELECT * FROM role_moment_participants").fetchall() == [("post", "r", "s", 1, 0)]
    assert db.execute("SELECT * FROM role_moment_comments").fetchall() == [
        ("comment", "post", "原评论", 12, None, None, None)
    ]
    with db:
        db.execute("INSERT INTO role_moment_comments VALUES ('reply','post','回复',13,'r','s','comment')")
        db.execute("INSERT INTO aiyu_imports VALUES ('digest','r','s',1,0,2,14)")
        db.execute("INSERT INTO chat_events VALUES ('img','c','m','picture',10),('call','c',NULL,'call',15)")
    check_statistics(db)
    try:
        with db:
            db.execute("INSERT INTO role_moment_participants VALUES ('post','r','other',1,0)")
    except sqlite3.IntegrityError:
        pass
    else:
        raise AssertionError("Unexpected cross-space access")
    with db:
        db.execute("DELETE FROM role_moment_comments WHERE id='comment'")
        assert not db.execute("SELECT * FROM role_moment_comments").fetchall()
        db.execute("DELETE FROM messages WHERE id='m'")
        assert db.execute("SELECT kind FROM chat_events").fetchall() == [("call",)]
        db.execute("DELETE FROM chats WHERE id='c'")
        db.execute("DELETE FROM roles WHERE id='r'")
        for table in ("chat_events", "aiyu_imports", "role_moments", "role_moment_participants"):
            assert not db.execute(f"SELECT * FROM {table}").fetchall(), table
        assert not db.execute("PRAGMA foreign_key_check").fetchall()
        assert db.execute("PRAGMA integrity_check").fetchone() == ("ok",)
    print(f"Room 40 -> 41 DDL, {len(actual)} table shapes, preserved rows, statistics, scope and cascades passed on host SQLite")


if __name__ == "__main__":
    with closing(database(40)) as old_db, closing(database(41)) as new_db:
        verify(old_db, new_db)
