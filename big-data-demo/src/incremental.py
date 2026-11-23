import argparse
from pathlib import Path

from pyspark.sql import DataFrame, SparkSession
from pyspark.sql.types import DateType
from pyspark.sql import functions as F

from src.common import create_spark, default_demo_dir


def write_date_partitions(orders: DataFrame, output_dir: Path) -> list[str]:
    if "order_date" not in orders.columns:
        raise ValueError("orders must contain order_date")
    if not isinstance(orders.schema["order_date"].dataType, DateType):
        raise TypeError("order_date must have Spark DateType")
    if orders.filter(F.col("order_date").isNull()).limit(1).count():
        raise ValueError("orders contain a null order_date")
    dates = [
        row["order_date"]
        for row in orders.select("order_date").distinct().orderBy("order_date").collect()
    ]
    written = []
    for partition_date in dates:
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
