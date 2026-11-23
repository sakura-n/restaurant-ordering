import csv
from datetime import date, datetime
from pathlib import Path

import pytest

from src.analytics import build_product_metrics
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


def test_incremental_partition_rerun_is_idempotent(spark, tmp_path):
    from src.incremental import write_date_partitions

    orders = spark.createDataFrame(
        [
            ("o1", "u1", "p1", 1, 5.0, date(2025, 1, 1)),
            ("o2", "u1", "p1", 2, 7.0, date(2025, 1, 2)),
        ],
        ["order_id", "user_id", "product_id", "quantity", "amount", "order_date"],
    )
    output = tmp_path / "incremental"
    write_date_partitions(orders, output)
    write_date_partitions(orders, output)
    first_date = spark.read.parquet(
        str(output / "order_date=2025-01-01")
    ).select("order_id").collect()
    second_date = spark.read.parquet(
        str(output / "order_date=2025-01-02")
    ).select("order_id").collect()
    assert [row.order_id for row in first_date] == ["o1"]
    assert [row.order_id for row in second_date] == ["o2"]


def test_incremental_rejects_timestamp_order_date(spark, tmp_path):
    from src.incremental import write_date_partitions

    orders = spark.createDataFrame(
        [("o1", datetime(2025, 1, 1, 12, 0, 0))],
        ["order_id", "order_date"],
    )

    with pytest.raises(TypeError, match="order_date must have Spark DateType"):
        write_date_partitions(orders, tmp_path / "incremental")


def test_streaming_available_now_preserves_invalid_rows(spark, tmp_path):
    from src.streaming import run_stream

    incoming = tmp_path / "incoming"
    incoming.mkdir()
    (incoming / "batch-1.csv").write_text(
        "order_id,user_id,product_id,quantity,amount,order_date\n"
        "o1,u1,p1,1,5.0,2025-01-01\n"
        "o2,u1,p1,1,broken,2025-01-01\n"
    )
    output = tmp_path / "sink"
    run_stream(incoming, output, tmp_path / "checkpoint", once=True, spark=spark)
    rows = spark.read.parquet(str(output)).orderBy("order_id").collect()
    assert [row.order_id for row in rows] == ["o1", "o2"]
    assert [row.is_valid for row in rows] == [True, False]
    assert rows[1].invalid_reason


def test_product_metrics_join_aggregate_and_rank(spark):
    orders = spark.createDataFrame(
        [
            ("o1", "u1", "p1", 2, 10.0, "2025-01-01"),
            ("o2", "u2", "p1", 1, 5.0, "2025-01-02"),
            ("o3", "u1", "p2", 1, 20.0, "2025-01-02"),
        ],
        ["order_id", "user_id", "product_id", "quantity", "amount", "order_date"],
    )
    users = spark.createDataFrame(
        [("u1", "east", "2024-01-01"), ("u2", "west", "2024-02-01")],
        ["user_id", "region", "signup_date"],
    )
    products = spark.createDataFrame(
        [("p1", "Tea", "grocery", 5.0), ("p2", "Pan", "home", 20.0)],
        ["product_id", "product_name", "category", "unit_price"],
    )
    rows = {
        row.product_id: row
        for row in build_product_metrics(orders, users, products).collect()
    }
    assert rows["p1"].order_count == 2
    assert rows["p1"].revenue == 15.0
    assert rows["p1"].avg_unit_price == 5.0
    assert rows["p1"].region_count == 2
    assert rows["p2"].revenue_rank == 1


def test_classify_orders_rejects_non_finite_amounts(spark):
    source = spark.createDataFrame(
        [
            ("nan", "u1", "p1", "1", "NaN", "2025-01-01"),
            ("positive-infinity", "u1", "p1", "1", "Infinity", "2025-01-01"),
            ("negative-infinity", "u1", "p1", "1", "-Infinity", "2025-01-01"),
        ],
        ["order_id", "user_id", "product_id", "quantity", "amount", "order_date"],
    )

    valid, rejected = classify_orders(source)

    assert valid.count() == 0
    rejected_rows = {row.order_id: row for row in rejected.collect()}
    assert set(rejected_rows) == {"nan", "positive-infinity", "negative-infinity"}
    assert all(row.invalid_reason == "invalid amount" for row in rejected_rows.values())


def test_streaming_available_now_rejects_non_finite_amounts(spark, tmp_path):
    from src.streaming import run_stream

    incoming = tmp_path / "incoming"
    incoming.mkdir()
    (incoming / "batch-1.csv").write_text(
        "order_id,user_id,product_id,quantity,amount,order_date\n"
        "nan,u1,p1,1,NaN,2025-01-01\n"
        "positive-infinity,u1,p1,1,Infinity,2025-01-01\n"
        "negative-infinity,u1,p1,1,-Infinity,2025-01-01\n"
    )
    output = tmp_path / "sink"
    run_stream(incoming, output, tmp_path / "checkpoint", once=True, spark=spark)

    rows = spark.read.parquet(str(output)).orderBy("order_id").collect()
    assert [row.order_id for row in rows] == [
        "nan", "negative-infinity", "positive-infinity"
    ]
    assert all(not row.is_valid for row in rows)
    assert all(row.invalid_reason == "invalid amount" for row in rows)
