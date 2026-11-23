import csv
from pathlib import Path

from src.generate_data import generate
from src.batch_etl import classify_orders


def read_csv(path: Path) -> list[dict[str, str]]:
    with path.open(newline="") as stream:
        return list(csv.DictReader(stream))


def test_generation_is_deterministic(tmp_path: Path) -> None:
    first = tmp_path / "first"
    second = tmp_path / "second"
    generate(first, order_count=20, seed=7)
    generate(second, order_count=20, seed=7)
    for name in ("users.csv", "products.csv", "orders.csv"):
        assert (first / name).read_bytes() == (second / name).read_bytes()


def test_generation_includes_expected_quality_cases(tmp_path: Path) -> None:
    generate(tmp_path, order_count=20, seed=7)
    rows = read_csv(tmp_path / "orders.csv")
    assert len(rows) == 21
    assert sum(row["order_id"] == rows[0]["order_id"] for row in rows) == 2
    assert rows[1]["amount"] == ""
    assert rows[2]["amount"] == "-9.99"
    assert rows[3]["order_date"] == "not-a-date"


def test_classify_orders_deduplicates_and_routes_invalid(spark):
    source = spark.createDataFrame(
        [
            ("o1", "u1", "p1", "2", "12.5", "2025-01-01"),
            ("o1", "u1", "p1", "2", "12.5", "2025-01-01"),
            ("o2", "u1", "p1", "1", None, "2025-01-02"),
            ("o3", "u1", "p1", "1", "-3", "2025-01-03"),
            ("o4", "u1", "p1", "1", "4", "not-a-date"),
        ],
        ["order_id", "user_id", "product_id", "quantity", "amount", "order_date"],
    )
    valid, rejected = classify_orders(source)
    assert [(row.order_id, row.amount, row.quantity) for row in valid.collect()] == [
        ("o1", 12.5, 2)
    ]
    assert valid.schema["amount"].dataType.simpleString() == "double"
    assert valid.schema["quantity"].dataType.simpleString() == "int"
    assert valid.schema["order_date"].dataType.simpleString() == "date"
    rejected_rows = rejected.collect()
    assert len(rejected_rows) == 4
    assert {row.order_id for row in rejected_rows} == {"o1", "o2", "o3", "o4"}
    reasons = {row.order_id: row.invalid_reason for row in rejected_rows}
    assert reasons == {
        "o1": "duplicate order_id",
        "o2": "invalid amount",
        "o3": "invalid amount",
        "o4": "invalid order_date",
    }
    assert all(row.invalid_reason for row in rejected_rows)
