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
