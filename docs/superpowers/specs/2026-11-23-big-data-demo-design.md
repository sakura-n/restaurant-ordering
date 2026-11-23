# Big Data Processing Demo Design

## Goal

Add a self-contained, locally runnable big-data processing tutorial under
`big-data-demo/`. It should demonstrate common processing patterns with
PySpark and synthetic e-commerce data, while explaining how each pattern maps
to a distributed deployment.

The demo is independent of the existing Spring AI application, stock-list
backend, and mini-program.

## Approaches considered

1. **One notebook or script:** quickest to start, but makes individual
   processing patterns hard to run, test, and extend.
2. **Modular local PySpark demo (selected):** separates data generation,
   batch processing, analytics, incremental processing, and streaming. It
   remains runnable on one machine and can document cluster adaptations.
3. **Dockerized multi-service cluster:** closer to production infrastructure,
   but brings substantial setup and resource requirements that distract from
   the processing examples.

## Scope and examples

The demo uses three related datasets: orders, users, and products. A
deterministic generator creates small default CSV files and accepts a size
parameter for larger local experiments. The generated data includes a small
number of deliberate duplicate, missing, and invalid records so quality
handling is observable.

Examples cover:

- Batch ETL: schema handling, null and invalid value treatment, deduplication,
  and clean/invalid output separation.
- Multi-table joins, grouped metrics, and window functions for ranking and
  time-based analysis.
- Date-partitioned incremental processing with repeatable, idempotent output.
- File-based Structured Streaming with a checkpoint and output sink.
- Tests over small fixed inputs for transformation rules and expected
  aggregation results.

This is a set of common learning examples, not an exhaustive catalog of all
big-data platforms or production architectures. It does not deploy a real
Hadoop/Spark cluster or require Kafka.

## Structure and interfaces

Create a separate `big-data-demo/` directory containing:

```text
big-data-demo/
├── README.md
├── requirements.txt
├── data/                 # generated locally; no bulky sample data committed
├── output/               # generated results and streaming checkpoints
├── src/
│   ├── generate_data.py
│   ├── batch_etl.py
│   ├── analytics.py
│   ├── incremental.py
│   └── streaming.py
└── tests/
    └── test_processing.py
```

Scripts are invoked from the demo directory and accept explicit input,
output, and data-size arguments where applicable. Paths default to locations
inside the demo directory. Generated `data/` and `output/` content is not
committed. The Python dependencies are isolated in the new directory and do
not alter the root Maven or mini-program dependency manifests.

## Data flow and behavior

The generator uses a fixed random seed by default, making datasets and
expected outcomes reproducible. The batch examples read CSV inputs, apply
explicit schemas and transformations, and write results beneath `output/`.
Incremental processing uses date partitions and safe repeat behavior. The
streaming example watches a local input directory, writes processed records
to a local sink, and maintains a checkpoint so its lifecycle is visible.

Invalid records are either routed to an inspectable invalid-data output or
reported as errors when the input cannot be processed safely. The examples
must not silently discard malformed records. README instructions explain
that a production deployment needs suitable distributed storage, checkpoint
management, and cluster configuration.

## Documentation and operation

The README explains:

- Supported runtime requirements, including Python and Java needed by local
  Spark.
- Environment setup and commands to generate data, run each example, run
  tests, and inspect outputs.
- Each example's purpose, input/output shape, key processing concepts, and
  expected behavior.
- How local file paths and execution settings would change for HDFS or
  object storage, and what additional infrastructure a real streaming or
  cluster deployment requires.

All commands should work from a clean checkout after the documented
environment setup. Default data volume is small for a quick first run; the
generator's size option is for local scale experiments, not a promise of
production-scale performance.

## Validation

- Run the data generator with the default seed and confirm all three inputs
  are produced deterministically.
- Run each batch, analytics, incremental, and streaming example using the
  documented commands and verify expected output files and schemas.
- Run the targeted tests for cleaning, deduplication, joins, aggregations,
  and repeat execution of incremental processing.
- Review generated outputs for the intentionally injected invalid cases and
  confirm they are either retained separately or cause a clear error.

## Non-goals

- Changing existing applications or root-level build configuration.
- Deploying or managing a real distributed cluster.
- Benchmarking production-scale throughput.
- Introducing Kafka, Hadoop services, orchestration, dashboards, or cloud
  credentials.
