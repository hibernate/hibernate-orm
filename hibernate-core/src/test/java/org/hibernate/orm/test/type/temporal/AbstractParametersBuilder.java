package org.hibernate.orm.test.type.temporal;

import org.hibernate.dialect.Dialect;
import org.hibernate.dialect.H2Dialect;
import org.hibernate.dialect.SpannerDialect;
import org.hibernate.type.internal.DirectJavaTimeJdbcTypeResolver;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * @author Steve Ebersole
 */
public class AbstractParametersBuilder<V,D extends Data<V>,B extends AbstractParametersBuilder<V,D,B>> {
	protected final Dialect dialect;

	private final List<Parameter<V,D>> result = new ArrayList<>();

	private final List<Class<? extends AbstractRemappingH2Dialect>> remappingDialectClasses = new ArrayList<>();

	private final Class<?> javaTimeType;

	private ZoneId forcedJdbcTimeZone = null;
	private boolean directJdbcOnly = false;

	protected AbstractParametersBuilder(Dialect dialect, Class<?> javaTimeType) {
		this.dialect = dialect;
		this.javaTimeType = javaTimeType;
		// Always test without remapping
		remappingDialectClasses.add( null );
	}

	protected boolean supportsDirectJdbc() {
		return DirectJavaTimeJdbcTypeResolver.resolve(
				javaTimeType,
				dialect.getDirectJavaTimeJdbcSupport()::supports
		) != null;
	}

	public B skippedForDialects(List<Class<?>> dialectsToSkip, Consumer<B> ifNotSkipped) {
		boolean skip = false;
		for ( Class<?> dialectClass : dialectsToSkip ) {
			if ( dialectClass.isInstance( dialect ) ) {
				skip = true;
				break;
			}
		}
		if ( !skip ) {
			ifNotSkipped.accept( thisAsB() );
		}
		return thisAsB();
	}

	public B skippedForDialects(Predicate<Dialect> skipPredicate, Consumer<B> ifNotSkipped) {
		if ( !skipPredicate.test( dialect ) ) {
			ifNotSkipped.accept( thisAsB() );
		}
		return thisAsB();
	}

	public B onlyDirectJdbc(Consumer<B> contributor) {
		if ( supportsDirectJdbc() ) {
			directJdbcOnly = true;
			try {
				contributor.accept( thisAsB() );
			}
			finally {
				directJdbcOnly = false;
			}
		}
		return thisAsB();
	}

	public B withForcedJdbcTimezone(String zoneIdString, Consumer<B> contributor) {
		this.forcedJdbcTimeZone = ZoneId.of( zoneIdString );
		try {
			contributor.accept( thisAsB() );
		}
		finally {
			this.forcedJdbcTimeZone = null;
		}
		return thisAsB();
	}

	@SafeVarargs
	public final B alsoTestRemappingsWithH2(Class<? extends AbstractRemappingH2Dialect>... dialectClasses) {
		if ( dialect instanceof H2Dialect && !dialect.convertsJdbcTemporalsUsingJavaTime() ) {
			// Only test remappings with H2
			Collections.addAll( remappingDialectClasses, dialectClasses );
		}
		return thisAsB();
	}

	protected final boolean isNanosecondPrecisionSupported() {
		// This used to return true for H2Dialect, but as of 1.4.197 h2 does not use ns precision by default anymore.
		// Bringing back ns precision would require timestamp(9) in the dialect class.
		return false;
	}

	protected final B add(ZoneId defaultJvmTimeZone, D testData) {
		for ( Class<? extends AbstractRemappingH2Dialect> remappingDialectClass : remappingDialectClasses ) {
			if ( forcedJdbcTimeZone != null && dialect instanceof SpannerDialect ) {
				// Spanner TIMESTAMP represents an absolute instant and is always interpreted as UTC;
				// using a different JDBC timezone can produce undesired results when reading/writing values, so we skip these tests.
				continue;
			}
			addParam( defaultJvmTimeZone, forcedJdbcTimeZone, remappingDialectClass, testData );
		}

		if ( forcedJdbcTimeZone == null ) {
			for ( ZoneId hibernateJdbcTimeZone : getHibernateJdbcTimeZonesToTest() ) {
				addParam( defaultJvmTimeZone, hibernateJdbcTimeZone, null, testData );
			}
		}
		return thisAsB();
	}

	private void addParam(
			ZoneId defaultJvmTimeZone,
			ZoneId forcedJdbcTimeZone,
			Class<? extends AbstractRemappingH2Dialect> remappingDialectClass,
			D testData) {
		var canDirectJdbc = supportsDirectJdbc() && remappingDialectClass == null;

		if ( !directJdbcOnly ) {
			result.add( new Parameter<>(
					new Environment( defaultJvmTimeZone, forcedJdbcTimeZone, remappingDialectClass, false ),
					testData
			) );
		}
		if ( canDirectJdbc ) {
			result.add( new Parameter<>(
					new Environment( defaultJvmTimeZone, forcedJdbcTimeZone, null, true, !directJdbcOnly ),
					testData
			) );
		}
	}

	protected Iterable<? extends ZoneId> getHibernateJdbcTimeZonesToTest() {
		if ( dialect instanceof SpannerDialect ) {
			// Spanner TIMESTAMP represents an absolute instant and is always interpreted as UTC.
			// To avoid undesired timezone conversions, do not override the JDBC timezone, or explicitly use UTC.
			return List.of( ZoneId.of( "UTC" ) );
		}
		return Arrays.asList( Timezones.ZONE_GMT, Timezones.ZONE_OSLO );
	}

	private B thisAsB() {
		//noinspection unchecked
		return (B) this;
	}

	public List<Parameter<V,D>> build() {
		return result;
	}
}
