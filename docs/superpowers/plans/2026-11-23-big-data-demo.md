# Big Data Processing Demo Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build an isolated, locally runnable PySpark tutorial in `big-data-demo/` that demonstrates common batch, analytics, incremental, and file-stream processing patterns using generated e-commerce data.

**Architecture:** Keep all Python dependencies, scripts, generated inputs/outputs, and tests inside `big-data-demo/`. Use deterministic CSV generation, shared Spark setup and schemas, separate processing scripts, and a README that explains local commands and cluster adaptations.

**Tech Stack:** Python 3.9+, PySpark 4.0.1, Java 17+, pytest 8.3.5, CSV and local Parquet.

## Global Constraints

- The demo is independent of the existing Spring AI application, stock-list backend, and mini-program.
- Keep Python dependencies isolated in `big-data-demo/requirements.txt`; do not change root Maven or mini-program dependency manifests.
- Default generated data volume is small; larger local experiments are configurable and are not represented as production-scale benchmarks.
- Do not require a real Hadoop/Spark cluster, Kafka, cloud credentials, or Docker services.
- Invalid records must be retained in an inspectable output or reported as a clear error; do not silently discard malformed records.
- Generated `data/` and `output/` content must not be committed.
- Use deterministic generation with seed `42` by default.

---

## File map

| File | Responsibility |
|---|---|
| `big-data-demo/.gitignore` | Exclude generated inputs, outputs, checkpoints, virtualenv, and Python cache files without changing root ignore behavior. |
| `big-data-demo/requirements.txt` | Pin PySpark and pytest versions for a reproducible local environment. |
| `big-data-demo/src/__init__.py` | Mark the scripts as an importable package for CLI and test imports. |
| `big-data-demo/src/common.py` | Define input schemas, demo paths, and a local Spark session factory shared by processing scripts. |
| `big-data-demo/src/generate_data.py` | Generate deterministic user, product, and order CSV files, including intentional data-quality examples. |
| `big-data-demo/src/batch_etl.py` | Read raw orders, classify valid/invalid records, deduplicate orders, and write Parquet outputs. |
| `big-data-demo/src/analytics.py` | Join clean orders to users/products and write grouped and window-ranked product metrics. |
| `big-data-demo/src/incremental.py` | Write one date partition per run and replace an existing date partition safely on rerun. |
| `big-data-demo/src/streaming.py` | Watch an incoming CSV directory and write all records with validity fields to a checkpointed local Parquet sink. |
| `big-data-demo/tests/conftest.py` | Create and stop a shared local Spark session for test modules. |
| `big-data-demo/tests/test_processing.py` | Verify deterministic generation, data-quality routing, joins/aggregations, incremental idempotence, and file-stream output. |
| `big-data-demo/README.md` | Document runtime setup, every command, each scenario's inputs/outputs/concepts, and cluster migration notes. |

## Task 1: Create isolated demo scaffolding and deterministic input data

**Files:**
- Create: `big-data-demo/.gitignore`
- Create: `big-data-demo/requirements.txt`
- Create: `big-data-demo/src/__init__.py`
- Create: `big-data-demo/src/common.py`
- Create: `big-data-demo/src/generate_data.py`
- Create: `big-data-demo/tests/conftest.py`
- Test: `big-data-demo/tests/test_processing.py`

**Interfaces:**
- `create_spark(app_name: str) -> SparkSession` in `src/common.py`.
- `default_demo_dir() -> Path` in `src/common.py`.
- `generate(output_dir: Path, order_count: int = 1000, seed: int = 42) -> None` in `src/generate_data.py`.
- CLI: `python -m src.generate_data [--output-dir PATH] [--orders N] [--seed N]`.
- Generated files: `users.csv`, `products.csv`, and `orders.csv`.
- Orders CSV fields: `order_id,user_id,product_id,quantity,amount,order_date`.
- Users CSV fields: `user_id,region,signup_date`.
- Products CSV fields: `product_id,product_name,category,unit_price`.

- [ ] **Step 1: Add failing generator tests**

Add a test that generates two small datasets with the same seed into separate
directories and compares all three CSV files byte-for-byte. Add a second test
that confirms the generator produces 20 unique orders plus one deliberate
duplicate, and that the duplicate, missing amount, negative amount, and
malformed date cases are present.

```python
import csv
from pathlib import Path

from src.generate_data import generate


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
```

The test reads named CSV columns so it does not depend on field ordering.

- [ ] **Step 2: Run the generator tests and verify failure**

Run from the repository root:

```bash
cd big-data-demo
python3 -m venv .venv
.venv/bin/python -m pip install -r requirements.txt
.venv/bin/python -m pytest tests/test_processing.py -k generation -q
```

Expected: collection fails because the demo package and `generate` function
do not exist yet. The virtual environment keeps PySpark/pytest out of the
existing application environments.

- [ ] **Step 3: Add isolated settings and shared Spark setup**

Pin dependencies:

```text
pyspark==4.0.1
pytest==8.3.5
```

Ignore generated data, output, Spark checkpoints, and bytecode in
`big-data-demo/.gitignore`:

```gitignore
.venv/
data/
output/
__pycache__/
.pytest_cache/
*.py[cod]
```

In `src/common.py`, define `DEFAULT_DEMO_DIR` as the parent of the `src`
directory, expose `default_demo_dir()`, define explicit string schemas for
orders/users/products, and implement `create_spark(app_name)` with
`master("local[*]")`, app name, and a session timezone of UTC. Do not infer
schemas for order input: reading fields as strings lets the transformations
identify malformed numeric and date values without dropping them during CSV
parsing.

In `tests/conftest.py`, define a session-scoped `spark` fixture that calls
`create_spark("big-data-demo-tests")` and stops the session after the test
session. This lets Spark transformation tests share one local JVM.

Use this exact shared setup:

```python
# src/common.py
from pathlib import Path

from pyspark.sql import DataFrame, SparkSession
from pyspark.sql.types import StringType, StructField, StructType

DEFAULT_DEMO_DIR = Path(__file__).resolve().parents[1]

ORDERS_SCHEMA = StructType(
    [
        StructField("order_id", StringType(), True),
        StructField("user_id", StringType(), True),
        StructField("product_id", StringType(), True),
        StructField("quantity", StringType(), True),
        StructField("amount", StringType(), True),
        StructField("order_date", StringType(), True),
    ]
)
USERS_SCHEMA = StructType(
    [
        StructField("user_id", StringType(), True),
        StructField("region", StringType(), True),
        StructField("signup_date", StringType(), True),
    ]
)
PRODUCTS_SCHEMA = StructType(
    [
        StructField("product_id", StringType(), True),
        StructField("product_name", StringType(), True),
        StructField("category", StringType(), True),
        StructField("unit_price", StringType(), True),
    ]
)


def default_demo_dir() -> Path:
    return DEFAULT_DEMO_DIR


def create_spark(app_name: str) -> SparkSession:
    return (
        SparkSession.builder.master("local[*]")
        .appName(app_name)
        .config("spark.sql.session.timeZone", "UTC")
        .getOrCreate()
    )


def read_orders(spark: SparkSession, path: Path) -> DataFrame:
    return (
        spark.read.option("header", "true")
        .schema(ORDERS_SCHEMA)
        .csv(str(path))
    )
```

```python
# tests/conftest.py
import pytest
from pyspark.sql import SparkSession

from src.common import create_spark


@pytest.fixture(scope="session")
def spark() -> SparkSession:
    session = create_spark("big-data-demo-tests")
    yield session
    session.stop()
```

- [ ] **Step 4: Implement the deterministic CSV generator**

Implement `generate` with Python's `csv.DictWriter` and `random.Random(seed)`.
Use stable IDs (`U00001`, `P00001`, `O0000001`) and dates selected from a
fixed range in 2025. Create at least five users and three products, assign
orders cyclically to existing users/products, and use the `order_count`
argument as the count of unique ordinary order IDs. Add one duplicate of the
first order row. For `order_count >= 5`, set order indexes 1, 2, and 3 to
missing amount, negative amount, and malformed date respectively. Create
parent directories before writing. Reject `order_count < 1` with
`ValueError("order_count must be at least 1")`.

The CLI must accept `--output-dir`, `--orders`, and `--seed`; default
`--output-dir` to `<demo>/data`, `--orders` to `1000`, and `--seed` to `42`.
Print the three generated paths and the unique order count.

Implement `src/generate_data.py` with these complete row and CLI rules:

```python
import argparse
import csv
import random
from datetime import date, timedelta
from pathlib import Path

from src.common import default_demo_dir


def generate(output_dir: Path, order_count: int = 1000, seed: int = 42) -> None:
    if order_count < 1:
        raise ValueError("order_count must be at least 1")
    output_dir.mkdir(parents=True, exist_ok=True)
    rng = random.Random(seed)
    user_count = max(5, order_count // 10)
    product_count = max(3, order_count // 100)
    regions = ["north", "south", "east", "west"]
    categories = ["grocery", "home", "electronics"]
    users = [
        {
            "user_id": f"U{index:05d}",
            "region": rng.choice(regions),
            "signup_date": (date(2024, 1, 1) + timedelta(days=index)).isoformat(),
        }
        for index in range(user_count)
    ]
    products = [
        {
            "product_id": f"P{index:05d}",
            "product_name": f"Product {index + 1}",
            "category": categories[index % len(categories)],
            "unit_price": f"{rng.uniform(1, 500):.2f}",
        }
        for index in range(product_count)
    ]
    orders = []
    start_date = date(2025, 1, 1)
    for index in range(order_count):
        order = {
            "order_id": f"O{index + 1:07d}",
            "user_id": users[index % user_count]["user_id"],
            "product_id": products[index % product_count]["product_id"],
            "quantity": str(rng.randint(1, 10)),
            "amount": f"{rng.uniform(1, 500):.2f}",
            "order_date": (start_date + timedelta(days=rng.randrange(365))).isoformat(),
        }
        orders.append(order)
    if order_count >= 5:
        orders[1]["amount"] = ""
        orders[2]["amount"] = "-9.99"
        orders[3]["order_date"] = "not-a-date"
    orders.append(orders[0].copy())

    datasets = {
        "users.csv": (["user_id", "region", "signup_date"], users),
        "products.csv": (["product_id", "product_name", "category", "unit_price"], products),
        "orders.csv": (
            ["order_id", "user_id", "product_id", "quantity", "amount", "order_date"],
            orders,
        ),
    }
    for filename, (fields, rows) in datasets.items():
        with (output_dir / filename).open("w", newline="", encoding="utf-8") as stream:
            writer = csv.DictWriter(stream, fieldnames=fields)
            writer.writeheader()
            writer.writerows(rows)


def main() -> None:
    parser = argparse.ArgumentParser(description="Generate deterministic e-commerce CSV data.")
    parser.add_argument("--output-dir", type=Path, default=default_demo_dir() / "data")
    parser.add_argument("--orders", type=int, default=1000)
    parser.add_argument("--seed", type=int, default=42)
    args = parser.parse_args()
    generate(args.output_dir, args.orders, args.seed)
    for filename in ("users.csv", "products.csv", "orders.csv"):
        print(args.output_dir / filename)
    print(f"Unique orders: {args.orders}")


if __name__ == "__main__":
    main()
```

- [ ] **Step 5: Run generator tests and verify success**

Run:

```bash
cd big-data-demo && .venv/bin/python -m pytest tests/test_processing.py -k generation -q
```

Expected: both generator tests pass; the output contains three CSV files,
and two same-seed runs are byte-identical.

- [ ] **Step 6: Commit the scaffolding**

```bash
git add big-data-demo/.gitignore big-data-demo/requirements.txt big-data-demo/src big-data-demo/tests/test_processing.py
git commit -m "feat: add big data demo data generator"
```

## Task 2: Implement batch ETL and data-quality routing

**Files:**
- Modify: `big-data-demo/src/common.py`
- Create: `big-data-demo/src/batch_etl.py`
- Modify: `big-data-demo/tests/test_processing.py`

**Interfaces:**
- `read_orders(spark: SparkSession, path: Path) -> DataFrame` in `common.py`.
- `classify_orders(orders: DataFrame) -> tuple[DataFrame, DataFrame]` in `batch_etl.py`, returning valid and rejected records.
- CLI: `python -m src.batch_etl [--input-dir PATH] [--output-dir PATH]`.
- Outputs: `<output>/clean/orders/` and `<output>/rejected/orders/`, both Parquet.

- [ ] **Step 1: Add failing batch ETL tests**

Build a fixed Spark DataFrame containing a valid order, a duplicate order ID,
a null amount, a negative amount, and an invalid date. Verify one canonical
valid record remains and that each rejected row carries a non-empty
`invalid_reason` that identifies the issue. The valid record's amount,
quantity, and date must be typed as `double`, `int`, and `date`.

```python
from src.batch_etl import classify_orders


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
```

- [ ] **Step 2: Run the batch test and verify failure**

Run:

```bash
cd big-data-demo && .venv/bin/python -m pytest tests/test_processing.py -k classify_orders -q
```

Expected: FAIL because `classify_orders` is not implemented.

- [ ] **Step 3: Implement typed reading and ordered validation**

Read CSV with the explicit all-string order schema and header enabled. In
`classify_orders`, parse quantity, amount, and date with Spark SQL `try_cast`
expressions so malformed values become null instead of throwing under ANSI
mode, and build `invalid_reason` from ordered checks for missing IDs, invalid
quantity, invalid/non-positive amount, and invalid date. Deduplicate by
`order_id`
using a window ordered by stable source field values; mark all subsequent
rows as `duplicate order_id` rather than silently dropping them. Return
valid rows with typed fields and rejected rows with the original input fields
plus `invalid_reason`.

The CLI creates Spark, reads `<input-dir>/orders.csv`, writes both Parquet
outputs in overwrite mode, and stops Spark in `finally`. Default input is
`<demo>/data`; default output is `<demo>/output`.

Use this implementation for the transformation and CLI:

```python
# src/batch_etl.py
import argparse
from pathlib import Path

from pyspark.sql import DataFrame, SparkSession, Window
from pyspark.sql import functions as F

from src.common import create_spark, default_demo_dir, read_orders


def classify_orders(orders: DataFrame) -> tuple[DataFrame, DataFrame]:
    typed = (
        orders.withColumn("_quantity", F.expr("try_cast(quantity AS INT)"))
        .withColumn("_amount", F.expr("try_cast(amount AS DOUBLE)"))
        .withColumn("_order_date", F.expr("try_cast(order_date AS DATE)"))
    )
    order_columns = ["user_id", "product_id", "quantity", "amount", "order_date"]
    duplicate_window = Window.partitionBy("order_id").orderBy(
        *[F.col(name).asc_nulls_last() for name in order_columns]
    )
    typed = typed.withColumn("_duplicate_number", F.row_number().over(duplicate_window))
    reason = (
        F.when(F.col("_duplicate_number") > 1, F.lit("duplicate order_id"))
        .when(
            F.col("order_id").isNull()
            | (F.trim("order_id") == "")
            | F.col("user_id").isNull()
            | (F.trim("user_id") == "")
            | F.col("product_id").isNull()
            | (F.trim("product_id") == ""),
            F.lit("missing identifier"),
        )
        .when(F.col("_quantity").isNull() | (F.col("_quantity") <= 0), F.lit("invalid quantity"))
        .when(F.col("_amount").isNull() | (F.col("_amount") <= 0), F.lit("invalid amount"))
        .when(F.col("_order_date").isNull(), F.lit("invalid order_date"))
    )
    typed = typed.withColumn("invalid_reason", reason)
    valid = typed.filter(F.col("invalid_reason").isNull()).select(
        "order_id",
        "user_id",
        "product_id",
        F.col("_quantity").alias("quantity"),
        F.col("_amount").alias("amount"),
        F.col("_order_date").alias("order_date"),
    )
    rejected = typed.filter(F.col("invalid_reason").isNotNull()).select(
        *orders.columns, "invalid_reason"
    )
    return valid, rejected


def main() -> None:
    parser = argparse.ArgumentParser(description="Clean e-commerce order CSV data.")
    parser.add_argument("--input-dir", type=Path, default=default_demo_dir() / "data")
    parser.add_argument("--output-dir", type=Path, default=default_demo_dir() / "output")
    args = parser.parse_args()
    spark = create_spark("big-data-batch-etl")
    try:
        orders = read_orders(spark, args.input_dir / "orders.csv")
        valid, rejected = classify_orders(orders)
        valid.write.mode("overwrite").parquet(str(args.output_dir / "clean" / "orders"))
        rejected.write.mode("overwrite").parquet(str(args.output_dir / "rejected" / "orders"))
    finally:
        spark.stop()


if __name__ == "__main__":
    main()
```

- [ ] **Step 4: Run batch tests and verify success**

Run:

```bash
cd big-data-demo && .venv/bin/python -m pytest tests/test_processing.py -k classify_orders -q
```

Expected: PASS; the duplicate and three malformed rows remain observable in
the rejected DataFrame and only the valid typed row appears in the clean
DataFrame.

- [ ] **Step 5: Commit batch ETL**

```bash
git add big-data-demo/src/common.py big-data-demo/src/batch_etl.py big-data-demo/tests/test_processing.py
git commit -m "feat: add batch data quality pipeline"
```

## Task 3: Add joins, aggregations, and window ranking

**Files:**
- Create: `big-data-demo/src/analytics.py`
- Modify: `big-data-demo/tests/test_processing.py`

**Interfaces:**
- `build_product_metrics(orders: DataFrame, users: DataFrame, products: DataFrame) -> DataFrame` in `analytics.py`.
- CLI: `python -m src.analytics [--data-dir PATH] [--clean-orders PATH] [--output-dir PATH]`.
- Defaults: `<demo>/data`, `<demo>/output/clean/orders`, and `<demo>/output`.
- Output: `<output>/analytics/product_metrics/`, Parquet with `category`, `product_id`, `product_name`, `order_count`, `revenue`, `avg_unit_price`, `region_count`, and `revenue_rank`.

- [ ] **Step 1: Add failing analytics test**

Create two valid orders for one product and one valid order for a second
product, plus two users in different regions and two product records. Assert
that joining produces correct per-product order counts and revenue, and that
the higher-revenue product has rank 1.

```python
from src.analytics import build_product_metrics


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
    rows = {row.product_id: row for row in build_product_metrics(orders, users, products).collect()}
    assert rows["p1"].order_count == 2
    assert rows["p1"].revenue == 15.0
    assert rows["p1"].avg_unit_price == 5.0
    assert rows["p1"].region_count == 2
    assert rows["p2"].revenue_rank == 1
```

- [ ] **Step 2: Run the analytics test and verify failure**

Run:

```bash
cd big-data-demo && .venv/bin/python -m pytest tests/test_processing.py -k product_metrics -q
```

Expected: FAIL because `build_product_metrics` is not implemented.

- [ ] **Step 3: Implement analytics transformations and CLI**

Join orders to users and products by their IDs, aggregate order count, amount
sum, and distinct region count by category and product, then add a
`dense_rank` window ordered by revenue descending and product ID ascending.
The output includes `region_count` so the user join contributes an observable
metric. Read users/products from `<data-dir>/users.csv` and
`<data-dir>/products.csv` with explicit string schemas, and cast
`unit_price` to double. Aggregate its average as `avg_unit_price`. Read clean
order Parquet from `--clean-orders`. Write the final frame to
`<output-dir>/analytics/product_metrics` as Parquet, and always stop the Spark
session after CLI execution.

Use this implementation for the transformation and CLI:

```python
# src/analytics.py
import argparse
from pathlib import Path

from pyspark.sql import DataFrame, SparkSession, Window
from pyspark.sql import functions as F

from src.common import (
    PRODUCTS_SCHEMA,
    USERS_SCHEMA,
    create_spark,
    default_demo_dir,
)


def build_product_metrics(
    orders: DataFrame, users: DataFrame, products: DataFrame
) -> DataFrame:
    joined = (
        orders.alias("o")
        .join(users.alias("u"), F.col("o.user_id") == F.col("u.user_id"), "inner")
        .join(products.alias("p"), F.col("o.product_id") == F.col("p.product_id"), "inner")
    )
    metrics = joined.groupBy(
        F.col("p.category").alias("category"),
        F.col("p.product_id").alias("product_id"),
        F.col("p.product_name").alias("product_name"),
    ).agg(
        F.countDistinct("o.order_id").alias("order_count"),
        F.sum("o.amount").alias("revenue"),
        F.avg(F.expr("try_cast(p.unit_price AS DOUBLE)")).alias("avg_unit_price"),
        F.countDistinct("u.region").alias("region_count"),
    )
    ranking = Window.orderBy(F.col("revenue").desc(), F.col("product_id").asc())
    return metrics.withColumn("revenue_rank", F.dense_rank().over(ranking))


def main() -> None:
    demo_dir = default_demo_dir()
    parser = argparse.ArgumentParser(description="Join and analyze e-commerce data.")
    parser.add_argument("--data-dir", type=Path, default=demo_dir / "data")
    parser.add_argument(
        "--clean-orders", type=Path, default=demo_dir / "output" / "clean" / "orders"
    )
    parser.add_argument("--output-dir", type=Path, default=demo_dir / "output")
    args = parser.parse_args()
    spark = create_spark("big-data-analytics")
    try:
        orders = spark.read.parquet(str(args.clean_orders))
        users = (
            spark.read.option("header", "true")
            .schema(USERS_SCHEMA)
            .csv(str(args.data_dir / "users.csv"))
        )
        products = (
            spark.read.option("header", "true")
            .schema(PRODUCTS_SCHEMA)
            .csv(str(args.data_dir / "products.csv"))
        )
        metrics = build_product_metrics(orders, users, products)
        metrics.write.mode("overwrite").parquet(
            str(args.output_dir / "analytics" / "product_metrics")
        )
    finally:
        spark.stop()


if __name__ == "__main__":
    main()
```

- [ ] **Step 4: Run analytics test and verify success**

Run:

```bash
cd big-data-demo && .venv/bin/python -m pytest tests/test_processing.py -k product_metrics -q
```

Expected: PASS with exact count/revenue values and the top revenue row
ranked first.

- [ ] **Step 5: Commit analytics**

```bash
git add big-data-demo/src/analytics.py big-data-demo/tests/test_processing.py
git commit -m "feat: add joined product analytics"
```

## Task 4: Add idempotent date-partitioned incremental processing

**Files:**
- Create: `big-data-demo/src/incremental.py`
- Modify: `big-data-demo/tests/test_processing.py`

**Interfaces:**
- `write_date_partitions(orders: DataFrame, output_dir: Path) -> list[str]` in `incremental.py`.
- CLI: `python -m src.incremental [--orders-path PATH] [--output-dir PATH]`.
- Defaults: `<demo>/output/clean/orders` and `<demo>/output/incremental`.
- Output: `<output>/order_date=YYYY-MM-DD/`, one Parquet dataset per date.

- [ ] **Step 1: Add failing idempotence test**

Create a two-date clean-orders DataFrame, invoke the writer twice, and verify
that each date directory remains readable and has the same row count and
order IDs after the second invocation. Confirm a date partition is not
duplicated by rerunning the same input.

```python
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
    actual = spark.read.parquet(str(output)).select("order_id").collect()
    assert sorted(row.order_id for row in actual) == ["o1", "o2"]
```

- [ ] **Step 2: Run the incremental test and verify failure**

Run:

```bash
cd big-data-demo && .venv/bin/python -m pytest tests/test_processing.py -k incremental_partition -q
```

Expected: FAIL because `write_date_partitions` is not implemented.

- [ ] **Step 3: Implement safe per-date replacement**

Enumerate the distinct ISO date strings present in the input in ascending
order. For each date, filter that day's rows and write to
`<output>/order_date=<date>/` using overwrite mode for that specific
directory, not the parent directory. Return the ordered date partition
names. The CLI reads cleaned order Parquet from `--orders-path`, defaulting
to `<demo>/output/clean/orders`, and writes to `--output-dir`, defaulting to
`<demo>/output/incremental`.

Add `from datetime import date` to the test and use this implementation:

```python
# src/incremental.py
import argparse
from datetime import date
from pathlib import Path

from pyspark.sql import DataFrame, SparkSession
from pyspark.sql import functions as F

from src.common import create_spark, default_demo_dir


def write_date_partitions(orders: DataFrame, output_dir: Path) -> list[str]:
    if "order_date" not in orders.columns:
        raise ValueError("orders must contain order_date")
    if orders.filter(F.col("order_date").isNull()).limit(1).count():
        raise ValueError("orders contain a null order_date")
    dates = [
        row["order_date"]
        for row in orders.select("order_date").distinct().orderBy("order_date").collect()
    ]
    written = []
    for partition_date in dates:
        if not isinstance(partition_date, date):
            raise TypeError("order_date must have Spark DateType")
        date_text = partition_date.isoformat()
        destination = output_dir / f"order_date={date_text}"
        (
            orders.filter(F.col("order_date") == F.lit(partition_date))
            .drop("order_date")
            .write.mode("overwrite")
            .parquet(str(destination))
        )
        written.append(date_text)
    return written


def main() -> None:
    demo_dir = default_demo_dir()
    parser = argparse.ArgumentParser(description="Write clean orders by date partition.")
    parser.add_argument(
        "--orders-path", type=Path, default=demo_dir / "output" / "clean" / "orders"
    )
    parser.add_argument(
        "--output-dir", type=Path, default=demo_dir / "output" / "incremental"
    )
    args = parser.parse_args()
    spark = create_spark("big-data-incremental")
    try:
        orders = spark.read.parquet(str(args.orders_path))
        partitions = write_date_partitions(orders, args.output_dir)
        print(f"Wrote {len(partitions)} date partitions: {', '.join(partitions)}")
    finally:
        spark.stop()


if __name__ == "__main__":
    main()
```

- [ ] **Step 4: Run incremental test and verify success**

Run:

```bash
cd big-data-demo && .venv/bin/python -m pytest tests/test_processing.py -k incremental_partition -q
```

Expected: PASS with exactly two output IDs after two writes.

- [ ] **Step 5: Commit incremental processing**

```bash
git add big-data-demo/src/incremental.py big-data-demo/tests/test_processing.py
git commit -m "feat: add idempotent incremental processing"
```

## Task 5: Add checkpointed file-based Structured Streaming

**Files:**
- Create: `big-data-demo/src/streaming.py`
- Modify: `big-data-demo/tests/test_processing.py`

**Interfaces:**
- `run_stream(input_dir: Path, output_dir: Path, checkpoint_dir: Path, once: bool = False, spark: Optional[SparkSession] = None) -> None` in `streaming.py`; import `Optional` from `typing` to retain Python 3.9 compatibility.
- CLI: `python -m src.streaming [--input-dir PATH] [--output-dir PATH] [--checkpoint-dir PATH] [--once]`.
- Defaults: `<demo>/data/incoming`, `<demo>/output/streaming/orders`, and `<demo>/output/checkpoints/orders`.
- Output keeps each input row and adds `is_valid` and `invalid_reason`; malformed records are visible rather than filtered.

- [ ] **Step 1: Add failing local streaming test**

Write a CSV into a temporary incoming directory, including one valid and one
invalid amount. Run the stream with `once=True`, read the Parquet sink, and
assert both records are present with different validity values.

```python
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
```

- [ ] **Step 2: Run streaming test and verify failure**

Run:

```bash
cd big-data-demo && .venv/bin/python -m pytest tests/test_processing.py -k streaming_available_now -q
```

Expected: FAIL because `run_stream` is not implemented.

- [ ] **Step 3: Implement file stream and checkpoint lifecycle**

Use the shared explicit all-string schema and Spark's CSV streaming source
with header enabled. Add `quantity_value`, `amount_value`, and
`order_date_value` using `try_cast`, plus `is_valid` and `invalid_reason`
columns. Do not filter invalid rows. Write Parquet in append mode with the
supplied checkpoint location. For `once=True`, use `Trigger.AvailableNow`;
otherwise use the normal continuous trigger and wait for termination. If no
Spark session is supplied, create and stop one inside `run_stream`; if a
session is supplied, leave its lifecycle to the caller. Resolve all three
paths and raise `ValueError` if any overlap (one path equals or is an
ancestor of another), then create the input directory if it is missing so
the watcher can start before files arrive.

Use this implementation for the stream and CLI:

```python
# src/streaming.py
import argparse
from pathlib import Path
from typing import Optional

from pyspark.sql import DataFrame, SparkSession
from pyspark.sql import functions as F
from pyspark.sql.streaming import StreamingQuery

from src.common import ORDERS_SCHEMA, create_spark, default_demo_dir


def _validate_paths(input_dir: Path, output_dir: Path, checkpoint_dir: Path) -> None:
    paths = [path.resolve() for path in (input_dir, output_dir, checkpoint_dir)]
    for index, left in enumerate(paths):
        for right in paths[index + 1 :]:
            if left == right or left in right.parents or right in left.parents:
                raise ValueError("input, output, and checkpoint paths must not overlap")


def _annotate_orders(rows: DataFrame) -> DataFrame:
    typed = (
        rows.withColumn("quantity_value", F.expr("try_cast(quantity AS INT)"))
        .withColumn("amount_value", F.expr("try_cast(amount AS DOUBLE)"))
        .withColumn("order_date_value", F.expr("try_cast(order_date AS DATE)"))
    )
    reason = (
        F.when(
            F.col("order_id").isNull()
            | (F.trim("order_id") == "")
            | F.col("user_id").isNull()
            | (F.trim("user_id") == "")
            | F.col("product_id").isNull()
            | (F.trim("product_id") == ""),
            F.lit("missing identifier"),
        )
        .when(
            F.col("quantity_value").isNull() | (F.col("quantity_value") <= 0),
            F.lit("invalid quantity"),
        )
        .when(
            F.col("amount_value").isNull() | (F.col("amount_value") <= 0),
            F.lit("invalid amount"),
        )
        .when(F.col("order_date_value").isNull(), F.lit("invalid order_date"))
    )
    return typed.withColumn("invalid_reason", reason).withColumn(
        "is_valid", F.col("invalid_reason").isNull()
    )


def run_stream(
    input_dir: Path,
    output_dir: Path,
    checkpoint_dir: Path,
    once: bool = False,
    spark: Optional[SparkSession] = None,
) -> None:
    _validate_paths(input_dir, output_dir, checkpoint_dir)
    input_dir.mkdir(parents=True, exist_ok=True)
    owns_spark = spark is None
    session = spark if spark is not None else create_spark("big-data-file-stream")
    try:
        rows = (
            session.readStream.option("header", "true")
            .schema(ORDERS_SCHEMA)
            .csv(str(input_dir))
        )
        writer = (
            _annotate_orders(rows).writeStream.outputMode("append")
            .format("parquet")
            .option("path", str(output_dir))
            .option("checkpointLocation", str(checkpoint_dir))
        )
        query: StreamingQuery
        if once:
            query = writer.trigger(availableNow=True).start()
        else:
            query = writer.start()
        query.awaitTermination()
    finally:
        if owns_spark:
            session.stop()


def main() -> None:
    demo_dir = default_demo_dir()
    parser = argparse.ArgumentParser(description="Process CSV files as a local Spark stream.")
    parser.add_argument("--input-dir", type=Path, default=demo_dir / "data" / "incoming")
    parser.add_argument(
        "--output-dir", type=Path, default=demo_dir / "output" / "streaming" / "orders"
    )
    parser.add_argument(
        "--checkpoint-dir", type=Path, default=demo_dir / "output" / "checkpoints" / "orders"
    )
    parser.add_argument("--once", action="store_true")
    args = parser.parse_args()
    run_stream(args.input_dir, args.output_dir, args.checkpoint_dir, once=args.once)


if __name__ == "__main__":
    main()
```

- [ ] **Step 4: Run streaming test and verify success**

Run:

```bash
cd big-data-demo && .venv/bin/python -m pytest tests/test_processing.py -k streaming_available_now -q
```

Expected: PASS; the valid and invalid records both appear in the sink and the
checkpoint directory is created.

- [ ] **Step 5: Commit streaming**

```bash
git add big-data-demo/src/streaming.py big-data-demo/tests/test_processing.py
git commit -m "feat: add checkpointed file streaming demo"
```

## Task 6: Document setup, scenario walkthroughs, and cluster adaptation

**Files:**
- Create: `big-data-demo/README.md`

**Interfaces:**
- All commands below must work from `big-data-demo/` after dependency installation.
- The incremental CLI defaults to `<demo>/output/clean/orders` and `<demo>/output/incremental`, and accepts `--orders-path` and `--output-dir`.
- Document generated paths, schemas, expected behaviors, and how to remove generated local data/output without requiring any external services.

- [ ] **Step 1: Add the README with exact runtime setup and commands**

Document Python 3.9+, Java 17+, creation of a virtual environment, dependency
installation, and list these demo commands verbatim:

```bash
python -m venv .venv
source .venv/bin/activate
python -m pip install -r requirements.txt
python -m src.generate_data
python -m src.batch_etl
python -m src.analytics
python -m src.incremental
python -m src.streaming --once
python -m pytest -q
```

Use these README headings and document each specified detail:

```markdown
# PySpark Big Data Processing Demo
## Runtime requirements
## Install and run
## Generated e-commerce data
## Batch ETL and data quality
## Multi-table analytics and window ranking
## Date-partitioned incremental processing
## File-based Structured Streaming
## Output locations
## Extending to a real cluster
## Cleaning generated files
```

Under each processing heading state its input paths, output paths, concepts,
and expected invalid-record behavior. Explain that continuous streaming uses
`python -m src.streaming` and exits with Ctrl-C. Under cleaning, state that
from the demo directory `rm -r data output` removes only generated inputs,
outputs, and checkpoints; `.venv` is a separate disposable environment.

- [ ] **Step 2: Document deployment extension points**

Explain that local CSV/Parquet paths can be replaced by HDFS or object-storage
URIs only after configuring the corresponding Hadoop filesystem connector,
credentials, and Spark runtime. Explain that the file stream demonstrates
Spark Structured Streaming semantics, not Kafka ingestion; a production
streaming deployment additionally needs a source/broker, durable checkpoint
storage, retention policy, monitoring, and cluster resource configuration.
Do not include real credentials or claim local-mode timings represent cluster
performance.

- [ ] **Step 3: Run the documented end-to-end flow**

Run from the demo directory:

```bash
.venv/bin/python -m src.generate_data
.venv/bin/python -m src.batch_etl
.venv/bin/python -m src.analytics
.venv/bin/python -m src.incremental
.venv/bin/python -m src.streaming --once
.venv/bin/python -m pytest -q
```

Expected: each command exits successfully; `data/` contains the three
generated CSVs; `output/` contains clean/rejected ETL data, product metrics,
date partitions, a streaming sink, and a checkpoint; tests pass.

- [ ] **Step 4: Verify generated outputs remain untracked**

Run:

```bash
git status --short --ignored big-data-demo
```

Expected: code, tests, and requirements from Tasks 1-5 are committed; generated
`data/`, `output/`, `.venv/`, and caches appear as ignored entries; the README
is the remaining untracked change until Task 6's commit.

- [ ] **Step 5: Commit documentation**

```bash
git add big-data-demo/README.md
git commit -m "docs: explain big data demo scenarios"
```

## Final self-review checklist

- The batch ETL, join/aggregation/window analysis, incremental partitions,
  and file-stream example each have an implementation and a targeted test.
- User, product, and order inputs are deterministic and locally generated.
- Invalid and duplicate rows remain observable.
- Every generated file and output is under `big-data-demo/` and ignored by Git.
- The README's commands and paths match the final CLI defaults exactly.
- No root Spring, mini-program, Maven, or npm files are changed.
