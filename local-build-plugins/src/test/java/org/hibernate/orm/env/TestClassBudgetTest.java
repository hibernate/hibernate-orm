package org.hibernate.orm.env;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Tests for [TestClassBudget].
///
/// @author Steve Ebersole
class TestClassBudgetTest {

	@Test
	void nothingOverBudgetYieldsNoOutput() {
		final var budget = new TestClassBudget( 10 );
		budget.record( "org.example.FastTest", 9_999, true );
		assertTrue( budget.report().isEmpty() );
	}

	@Test
	void exactlyAtBudgetIsNotReported() {
		final var budget = new TestClassBudget( 10 );
		budget.record( "org.example.AtBudgetTest", 10_000, true );
		budget.record( "org.example.OverBudgetTest", 10_001, true );

		final var report = budget.report();
		assertEquals( 3, report.size() );
		assertEquals( "Test classes over the 10s time budget (1):", report.get( 0 ) );
		assertEquals( "    10.0s  org.example.OverBudgetTest", report.get( 1 ) );
		assertEquals( "See AGENTS.md, \"Testing\", for guidance on keeping test classes fast.", report.get( 2 ) );
	}

	@Test
	void classesAreOrderedSlowestFirst() {
		final var budget = new TestClassBudget( 1 );
		budget.record( "org.example.MiddleTest", 3_000, true );
		budget.record( "org.example.SlowestTest", 52_700, true );
		budget.record( "org.example.LeastSlowTest", 2_000, true );

		final var report = budget.report();
		assertEquals( "Test classes over the 1s time budget (3):", report.get( 0 ) );
		assertEquals( "    52.7s  org.example.SlowestTest", report.get( 1 ) );
		assertEquals( "     3.0s  org.example.MiddleTest", report.get( 2 ) );
		assertEquals( "     2.0s  org.example.LeastSlowTest", report.get( 3 ) );
	}

	@Test
	void listingIsCappedAndRemainderIsCounted() {
		final var budget = new TestClassBudget( 1 );
		final int overBudget = TestClassBudget.MAX_LISTED + 5;
		for ( int i = 0; i < overBudget; i++ ) {
			budget.record( "org.example.Slow" + i + "Test", 2_000 + i, true );
		}

		final var report = budget.report();
		// header + capped listing + remainder line + footer
		assertEquals( TestClassBudget.MAX_LISTED + 3, report.size() );
		assertEquals( "Test classes over the 1s time budget (" + overBudget + "):", report.get( 0 ) );
		assertEquals( "  ... and 5 more", report.get( TestClassBudget.MAX_LISTED + 1 ) );
	}

	@Test
	void durationsForTheSameClassAreSummed() {
		final var budget = new TestClassBudget( 10 );
		budget.record( "org.example.RepeatedTest", 6_000, true );
		budget.record( "org.example.RepeatedTest", 6_000, true );

		final var report = budget.report();
		assertEquals( "    12.0s  org.example.RepeatedTest", report.get( 1 ) );
	}

	@Test
	void nestedClassesAreAttributedToTheTopLevelClass() {
		final var budget = new TestClassBudget( 10 );
		budget.record( "org.example.OuterTest$Inner", 6_000, true );
		budget.record( "org.example.OuterTest$Other$Deep", 6_000, true );

		final var report = budget.report();
		assertEquals( "Test classes over the 10s time budget (1):", report.get( 0 ) );
		assertEquals( "    12.0s  org.example.OuterTest", report.get( 1 ) );
	}

	@Test
	void entirelySkippedClassesAreNeverReported() {
		final var budget = new TestClassBudget( 10 );
		budget.record( "org.example.SkippedTest", 60_000, false );
		assertTrue( budget.report().isEmpty() );
	}

	@Test
	void zeroBudgetDisablesTheCheck() {
		final var budget = new TestClassBudget( 0 );
		budget.record( "org.example.SlowTest", 60_000, true );
		assertTrue( budget.report().isEmpty() );
	}

	@Test
	void defaultBudgetAppliesToH2Only() {
		assertEquals( TestClassBudget.DEFAULT_H2_BUDGET_SECONDS, TestClassBudget.resolveBudgetSeconds( "h2", null ) );
		assertEquals( 0, TestClassBudget.resolveBudgetSeconds( "postgresql", null ) );
		assertEquals( 0, TestClassBudget.resolveBudgetSeconds( null, null ) );
	}

	@Test
	void explicitBudgetAppliesToAnyDatabase() {
		assertEquals( 30, TestClassBudget.resolveBudgetSeconds( "oracle", "30" ) );
		assertEquals( 5, TestClassBudget.resolveBudgetSeconds( "h2", " 5 " ) );
		assertEquals( 0, TestClassBudget.resolveBudgetSeconds( "h2", "0" ) );
	}

	@Test
	void invalidBudgetIsRejectedNamingTheProperty() {
		final var notNumeric = assertThrows(
				IllegalArgumentException.class,
				() -> TestClassBudget.resolveBudgetSeconds( "h2", "ten" )
		);
		assertTrue( notNumeric.getMessage().contains( TestClassBudget.BUDGET_PROPERTY ) );

		final var negative = assertThrows(
				IllegalArgumentException.class,
				() -> TestClassBudget.resolveBudgetSeconds( "h2", "-1" )
		);
		assertTrue( negative.getMessage().contains( TestClassBudget.BUDGET_PROPERTY ) );
	}
}
