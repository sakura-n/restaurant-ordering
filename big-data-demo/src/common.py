# src/common.py
from pathlib import Path

from pyspark.sql import Column, DataFrame, SparkSession, functions as F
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


def is_finite_positive_amount(amount: Column) -> Column:
    return (
        amount.isNotNull() & ~F.isnan(amount) & (amount > 0) & (amount < float("inf"))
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
