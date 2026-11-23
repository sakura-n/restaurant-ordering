import argparse
from pathlib import Path
from typing import Optional

from pyspark.sql import DataFrame, SparkSession
from pyspark.sql import functions as F
from pyspark.sql.streaming import StreamingQuery

from src.common import (
    ORDERS_SCHEMA,
    create_spark,
    default_demo_dir,
    is_finite_positive_amount,
)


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
            ~is_finite_positive_amount(F.col("amount_value")),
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
