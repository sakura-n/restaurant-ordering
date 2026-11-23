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
