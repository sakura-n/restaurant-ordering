# PySpark Big Data Processing Demo

## Runtime requirements

- Python 3.9 or newer
- Java 17 or newer
- PySpark and pytest as pinned in `requirements.txt`

This demo runs Spark in local mode; it does not require Hadoop, a Spark cluster, Kafka, Docker, or cloud credentials.

## Install and run

From the `big-data-demo/` directory:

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

The rest of this section can also be run with the `.venv/bin/python` form, for example after setup:

```bash
.venv/bin/python -m src.generate_data
.venv/bin/python -m src.batch_etl
.venv/bin/python -m src.analytics
.venv/bin/python -m src.incremental
.venv/bin/python -m src.streaming --once
.venv/bin/python -m pytest -q
```

Stop continuous streaming with Ctrl-C.

## Generated e-commerce data

`python -m src.generate_data` deterministically generates local CSV inputs under `data/` using seed `42` by default and 1,000 unique orders. Larger experiments can be configured with `--orders`, `--seed`, and `--output-dir`.

- `data/users.csv`: `user_id`, `region`, `signup_date`
- `data/products.csv`: `product_id`, `product_name`, `category`, `unit_price`
- `data/orders.csv`: `order_id`, `user_id`, `product_id`, `quantity`, `amount`, `order_date`

The default generator appends one duplicate of the first order, and for 1000 orders makes the following rows inspectably invalid: an empty amount, a negative amount, and a malformed order date.

## Batch ETL and data quality

Input: `data/orders.csv`.

Output:

- `output/clean/orders`: typed, deduplicated valid orders as Parquet
- `output/rejected/orders`: original CSV fields plus `invalid_reason` as Parquet

Concepts: CSV schema inference avoidance, Spark `try_cast`, duplicate `order_id` detection, validation, and typed Parquet output. The batch loader uses the same duplicate rule as the quality tests: valid rows keep integer quantity, double amount, and date-typed `order_date` values; every invalid or duplicate row is retained in `output/rejected/orders` with a clear reason instead of being silently discarded.

Run with `python -m src.batch_etl`. The CLI accepts `--input-dir` and `--output-dir`.

## Multi-table analytics and window ranking

Inputs:

- `output/clean/orders`
- `data/users.csv`
- `data/products.csv`

Output: `output/analytics/product_metrics`.

The analytics stage performs inner joins among orders, users, and products, aggregates distinct order count, revenue, average unit price, and distinct region count by product/category, then applies a dense revenue ranking across products. Invalid and duplicate order rows do not enter this stage because batch ETL routes them to the rejected Parquet dataset.

Run with `python -m src.analytics`. The CLI accepts `--data-dir`, `--clean-orders`, and `--output-dir`.

## Date-partitioned incremental processing

Input: `output/clean/orders`.

Output: `output/incremental/order_date=YYYY-MM-DD/` directories, with Parquet files below them and `order_date` excluded from each partition's fields.

Concept: Spark reads the cleaned order dataset, verifies a non-null Spark `DateType` `order_date`, and overwrites one idempotent partition per date. Invalid dates should already have been routed to the ETL rejected dataset and cannot enter this stage. Rerunning the CLI replaces each date partition rather than duplicating it.

The incremental CLI defaults to `<demo>/output/clean/orders` and `<demo>/output/incremental`, and accepts `--orders-path` and `--output-dir`:

```bash
python -m src.incremental
```

## File-based Structured Streaming

Input: `data/incoming/` (CSV files may be dropped into this directory).

Outputs:

- `output/streaming/orders`: append-mode Parquet streaming sink
- `output/checkpoints/orders`: durable local streaming checkpoint metadata

The stream reads CSV files with the explicit order schema, annotates every row with `is_valid` and `invalid_reason`, and preserves malformed rows as observable sink records rather than dropping them. `python -m src.streaming --once` processes currently available input once and exits. `python -m src.streaming` starts continuous file streaming and exits with Ctrl-C.

The CLI accepts `--input-dir`, `--output-dir`, and `--checkpoint-dir`.

## Output locations

- `data/users.csv`, `data/products.csv`, `data/orders.csv`
- `output/clean/orders`
- `output/rejected/orders`
- `output/analytics/product_metrics`
- `output/incremental/order_date=YYYY-MM-DD/`
- `output/streaming/orders`
- `output/checkpoints/orders`

The default batch and streaming output paths are resolved relative to this demo directory.

## Extending to a real cluster

Local CSV and Parquet paths can be replaced by HDFS or object-storage URIs only after configuring the corresponding Hadoop filesystem connector, credentials, and Spark runtime. Credentials must be supplied through the target platform's normal secure configuration; this README and repository contain no real credentials.

The file stream demonstrates Spark Structured Streaming semantics, not Kafka ingestion. A production streaming deployment additionally needs a source or broker, durable checkpoint storage, retention policy, monitoring, and appropriate cluster resource configuration.

All execution and test timings in this repository are local-mode observations only and must not be represented as production-scale benchmarks or cluster performance expectations.

## Cleaning generated files

From the demo directory, remove only generated inputs, outputs, and streaming checkpoints with:

```bash
rm -r data output
```

`.venv` is a separate disposable environment and is not removed by this command. It can be removed explicitly with `rm -r .venv` if desired.
