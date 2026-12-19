package org.hibernate.orm.env;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/// Tracks the wall-clock time of test classes and reports those which exceed
/// a per-class time budget.
///
/// The report is advisory. It never affects the outcome of a test task.
///
/// @author Steve Ebersole
public class TestClassBudget {
	/// The Gradle property used to set the budget, in whole seconds.
	public static final String BUDGET_PROPERTY = "test.classBudgetSeconds";

	/// The budget applied by default when testing against H2.
	public static final int DEFAULT_H2_BUDGET_SECONDS = 10;

	/// The maximum number of classes listed in a report.
	public static final int MAX_LISTED = 100;

	private final int budgetSeconds;
	private final Map<String, Long> millisByClass = new HashMap<>();

	public TestClassBudget(int budgetSeconds) {
		if ( budgetSeconds < 0 ) {
			throw new IllegalArgumentException( "Budget must not be negative: " + budgetSeconds );
		}
		this.budgetSeconds = budgetSeconds;
	}

	/// Resolves the budget to apply, in seconds. Zero means the check is disabled.
	///
	/// An explicit value applies to any database. Without one, the default
	/// budget applies to H2 only, since that is what it is calibrated for.
	///
	/// @param db The name of the database being tested against
	/// @param budgetOverride The value of [#BUDGET_PROPERTY], or `null` if not set
	///
	/// @throws IllegalArgumentException if the explicit value is not a non-negative integer
	public static int resolveBudgetSeconds(String db, String budgetOverride) {
		if ( budgetOverride != null ) {
			final int seconds;
			try {
				seconds = Integer.parseInt( budgetOverride.trim() );
			}
			catch (NumberFormatException e) {
				throw invalidBudget( budgetOverride );
			}
			if ( seconds < 0 ) {
				throw invalidBudget( budgetOverride );
			}
			return seconds;
		}
		return "h2".equals( db ) ? DEFAULT_H2_BUDGET_SECONDS : 0;
	}

	private static IllegalArgumentException invalidBudget(String value) {
		return new IllegalArgumentException(
				"Property '" + BUDGET_PROPERTY + "' must be a non-negative whole number of seconds, but was '" + value + "'"
		);
	}

	/// Records one execution of a test class. Durations recorded for the same
	/// top-level class are summed, and nested classes are attributed to their
	/// top-level class.
	///
	/// @param className The name of the executed test class
	/// @param millis The wall-clock duration of the execution
	/// @param executed Whether at least one test in the class was actually run
	public synchronized void record(String className, long millis, boolean executed) {
		if ( !executed ) {
			return;
		}
		millisByClass.merge( topLevelClassName( className ), millis, Long::sum );
	}

	private static String topLevelClassName(String className) {
		final int nestedSeparator = className.indexOf( '$' );
		return nestedSeparator < 0 ? className : className.substring( 0, nestedSeparator );
	}

	/// The lines of the report, slowest class first. Empty when the check is
	/// disabled or no class exceeded the budget.
	public synchronized List<String> report() {
		if ( budgetSeconds == 0 ) {
			return List.of();
		}

		final long budgetMillis = budgetSeconds * 1000L;
		final var overBudget = new ArrayList<Map.Entry<String, Long>>();
		for ( var entry : millisByClass.entrySet() ) {
			if ( entry.getValue() > budgetMillis ) {
				overBudget.add( entry );
			}
		}
		if ( overBudget.isEmpty() ) {
			return List.of();
		}

		overBudget.sort(
				Map.Entry.<String, Long>comparingByValue( Comparator.reverseOrder() )
						.thenComparing( Map.Entry.comparingByKey() )
		);

		final var lines = new ArrayList<String>();
		lines.add( "Test classes over the " + budgetSeconds + "s time budget (" + overBudget.size() + "):" );
		final int listed = Math.min( overBudget.size(), MAX_LISTED );
		for ( int i = 0; i < listed; i++ ) {
			final var entry = overBudget.get( i );
			lines.add( String.format( Locale.ROOT, "  %6.1fs  %s", entry.getValue() / 1000.0, entry.getKey() ) );
		}
		if ( overBudget.size() > listed ) {
			lines.add( "  ... and " + ( overBudget.size() - listed ) + " more" );
		}
		lines.add( "See AGENTS.md, \"Testing\", for guidance on keeping test classes fast." );
		return lines;
	}
}
