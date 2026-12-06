package org.hibernate.benchmark.loading;

import java.util.Collection;
import java.util.List;

import org.openjdk.jmh.infra.BenchmarkParams;
import org.openjdk.jmh.infra.IterationParams;
import org.openjdk.jmh.profile.InternalProfiler;
import org.openjdk.jmh.results.AggregationPolicy;
import org.openjdk.jmh.results.IterationResult;
import org.openjdk.jmh.results.Result;
import org.openjdk.jmh.results.ScalarResult;

/// JVM process CPU time per operation, including GC and compiler threads.
/// Complements JMH elapsed time and the GC profiler's normalized allocation.
public class ProcessCpuProfiler implements InternalProfiler {
	private final ProcessHandle process = ProcessHandle.current();
	private long before;

	private long cpuTime() {
		return process.info().totalCpuDuration().orElseThrow().toNanos();
	}

	@Override
	public String getDescription() {
		return "JVM process CPU time per operation";
	}

	@Override
	public void beforeIteration(BenchmarkParams benchmarkParams, IterationParams iterationParams) {
		before = cpuTime();
	}

	@Override
	public Collection<? extends Result> afterIteration(
			BenchmarkParams benchmarkParams,
			IterationParams iterationParams,
			IterationResult result
	) {
		var elapsed = cpuTime() - before;
		return List.of( new ScalarResult(
				"cpu.time",
				(double) elapsed / result.getMetadata().getAllOps(),
				"ns/op",
				AggregationPolicy.AVG
		) );
	}
}
