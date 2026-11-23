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
