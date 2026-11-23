import argparse
from pathlib import Path

from pyspark.sql import DataFrame, SparkSession, Window
from pyspark.sql import functions as F

from src.common import (
    create_spark,
    default_demo_dir,
    is_finite_positive_amount,
    read_orders,
)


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
        .when(~is_finite_positive_amount(F.col("_amount")), F.lit("invalid amount"))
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
