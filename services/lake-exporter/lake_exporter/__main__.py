"""python -m lake_exporter export | setup | verify | query "SQL" | grants | tables | golden"""
import os
import sys

from . import export, golden, lake, setup, verify
from .tables import TABLES, grants_sql


def print_table(columns, rows):
    print(" | ".join(columns))
    for row in rows:
        print(" | ".join("" if v is None else str(v) for v in row))


def main(argv):
    command = argv[1] if len(argv) > 1 else ""
    env = dict(os.environ)
    if command == "export":
        for written in export.run(env):
            print(f"{written.table:<18} {written.rows:>6} rows  {'written' if written.changed else 'unchanged'}")
        return 0
    if command == "setup":
        setup.run(env)
        print("Lake login and grants are up to date")
        return 0
    if command == "verify":
        outcomes, leaks, smallest = verify.run(env)
        for outcome in outcomes:
            print(f"{'match' if outcome.matches else 'DIFFERENT':<9} {outcome.question}")
            if not outcome.matches:
                print(f"          source {outcome.source}\n          lake   {outcome.lake}")
        print(f"{'none' if not leaks else 'FOUND':<9} Clients' names, emails, phone numbers, addresses or ids in the lake"
              + ("" if not leaks else f": {len(leaks)}"))
        min_group = int(env.get("LAKE_MIN_GROUP", export.MIN_GROUP))
        small = smallest is not None and smallest < min_group
        print(f"{'SMALL' if small else 'ok':<9} Fewest clients sharing a gender, age band and postal sector: {smallest} (at least {min_group})")
        return 0 if all(o.matches for o in outcomes) and not leaks and not small else 1
    if command == "query" and len(argv) > 2:
        result = lake.query_engine(lake.open_catalog(env)).execute(argv[2])
        print_table([column[0] for column in result.description], result.fetchall())
        return 0
    if command == "golden":
        duck = lake.query_engine(lake.open_catalog(env))
        for item in golden.QUESTIONS:
            result = duck.execute(item.sql)
            print(f"\n## {item.question}\n")
            print_table([c[0] for c in result.description], result.fetchall())
        return 0
    if command == "grants":
        for database, lines in grants_sql().items():
            print(f"-- in database {database}")
            print("\n".join(lines))
        return 0
    if command == "tables":
        for table in TABLES:
            print(f"{table.name:<18} {table.description}")
        return 0
    print(__doc__, file=sys.stderr)
    return 2


if __name__ == "__main__":
    sys.exit(main(sys.argv))
