package org.hibernate.orm.post;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

import org.hibernate.orm.post.LoggingDiagnostic.Cause;
import org.hibernate.orm.post.LoggingModel.Declaration;
import org.hibernate.orm.post.LoggingModel.Message;
import org.hibernate.orm.post.LoggingModel.Range;

import org.hibernate.testing.orm.junit.Jira;
import org.junit.jupiter.api.Test;

import static org.hibernate.internal.log.SubSystemLogging.PROJECT_CODE;
import static org.hibernate.orm.post.LoggingModel.INHERIT;
import static org.hibernate.orm.post.LoggingModel.NONE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Message id rules applied to hand-built models.
///
/// @author Steve Ebersole
public class LoggingValidatorTests {
	private static final String BASE = "org.hibernate.orm.";

	private final LoggingValidator validator = new LoggingValidator();

	@Test
	public void validLayoutPasses() {
		final List<LoggingDiagnostic> diagnostics = validator.validateAggregate( validModel() );
		assertTrue( diagnostics.isEmpty(), diagnostics::toString );
	}

	@Test
	public void validModulePasses() {
		final List<LoggingDiagnostic> diagnostics = validator.validateModule( validModel() );
		assertTrue( diagnostics.isEmpty(), diagnostics::toString );
	}

	@Test
	public void directRangeMayEqualLeafBlock() {
		final Declaration leaf = logger( "core", "LeafLogging", "cache.query.results", range( 733100, 733199 ), range( 733100, 733199 ) );
		assertNoCause( validator.validateModule( model( leaf ) ), Cause.DIRECT_RANGE_OUTSIDE_BLOCK );
	}

	@Test
	public void blankDescriptionIsRejected() {
		final Declaration blank = new Declaration(
				"core", "BlankLogging", BASE + "blank", " ", null, null, List.of(), List.of()
		);
		assertCauses( validator.validateModule( model( blank ) ), Cause.BLANK_METADATA );
	}

	@Test
	public void repeatedAndSelfReferentialRelatedCategoriesAreRejected() {
		final Declaration plain = new Declaration(
				"core",
				"PlainLogging",
				BASE + "plain",
				"plain",
				null,
				null,
				List.of(),
				List.of(),
				null,
				List.of( BASE + "plain", BASE + "other", BASE + "other" )
		);
		assertCauses( validator.validateModule( model( plain ) ), Cause.INVALID_RELATED, Cause.INVALID_RELATED );
	}

	@Test
	public void relatedCategoryMustBeDeclaredSomewhere() {
		final Declaration plain = new Declaration(
				"core", "PlainLogging", BASE + "plain", "plain", null, null, List.of(), List.of(), null, List.of( BASE + "other" )
		);
		final Declaration other = new Declaration(
				"spatial", "OtherLogging", BASE + "other", "other", null, null, List.of(), List.of()
		);
		// one module cannot know the categories of another
		assertNoCause( validator.validateModule( model( plain ) ), Cause.INVALID_RELATED );
		assertCauses( validator.validateAggregate( model( plain ) ), Cause.INVALID_RELATED );
		assertNoCause( validator.validateAggregate( model( plain, other ) ), Cause.INVALID_RELATED );
	}

	@Test
	public void blockWithoutCategoryIsRejected() {
		final Declaration declaration = new Declaration(
				"core", "NoCategory", null, null, null, range( 730000, 739999 ), List.of(), List.of()
		);
		assertCauses( validator.validateModule( model( declaration ) ), Cause.MISSING_CATEGORY );
	}

	@Test
	public void loggerWithoutCategoryOrRangeIsRejected() {
		final Declaration declaration = new Declaration(
				"core", "Bare", null, null, PROJECT_CODE, null, List.of(), List.of()
		);
		assertCauses( validator.validateModule( model( declaration ) ), Cause.MISSING_CATEGORY, Cause.MISSING_DIRECT_RANGE );
	}

	@Test
	public void holderWithMessageMethodIsRejected() {
		final Declaration holder = new Declaration(
				"core",
				"CacheLogging",
				BASE + "cache",
				"Caching",
				null,
				range( 730000, 739999 ),
				List.of(),
				List.of( message( "cacheHit", NONE ) )
		);
		assertCauses( validator.validateModule( model( holder ) ), Cause.INVALID_HOLDER );
	}

	@Test
	public void holderWithDirectRangeIsRejected() {
		final Declaration holder = new Declaration(
				"core",
				"CacheLogging",
				BASE + "cache",
				"Caching",
				null,
				range( 730000, 739999 ),
				List.of( range( 730001, 730099 ) ),
				List.of()
		);
		assertCauses( validator.validateModule( model( holder ) ), Cause.INVALID_HOLDER );
	}

	@Test
	public void plainHolderNeedsNoReservation() {
		final Declaration plain = new Declaration(
				"core", "BindLogging", BASE + "jdbc.bind", "Binding", null, null, List.of(), List.of()
		);
		assertTrue( validator.validateAggregate( model( plain ) ).isEmpty() );
	}

	@Test
	public void reversedRangeIsRejected() {
		final Declaration declaration = logger( "core", "Reversed", "cache.access", range( 731999, 731000 ), range( 731001, 731099 ) );
		assertCause( validator.validateModule( model( declaration ) ), Cause.INVALID_RANGE );
	}

	@Test
	public void layoutBoundsAreInclusive() {
		final Declaration first = logger( "core", "First", "first", range( 200000, 204999 ), range( 200001, 200099 ) );
		final Declaration last = logger( "core", "Last", "last", range( 875000, 879999 ), range( 879901, 879999 ) );
		final List<LoggingDiagnostic> diagnostics = validator.validateAggregate( model( first, last ) );
		assertTrue( diagnostics.isEmpty(), diagnostics::toString );
	}

	@Test
	public void rangesOutsideLayoutAreRejected() {
		assertCause(
				validator.validateModule( model( logger( "core", "Low", "low", range( 199999, 204999 ), range( 200001, 200099 ) ) ) ),
				Cause.OUTSIDE_LAYOUT
		);
		assertCause(
				validator.validateModule( model( logger( "core", "High", "high", range( 875000, 880000 ), range( 875001, 875099 ) ) ) ),
				Cause.OUTSIDE_LAYOUT
		);
		assertCause(
				validator.validateModule( model( logger( "core", "Excluded", "excluded", range( 800000, 804999 ), range( 800001, 800099 ) ) ) ),
				Cause.OUTSIDE_LAYOUT
		);
		assertCause(
				validator.validateModule( model( logger( "core", "Spanning", "spanning", range( 795000, 810000 ), range( 795001, 795099 ) ) ) ),
				Cause.OUTSIDE_LAYOUT
		);
	}

	@Test
	public void emptyReservationOutsideLayoutIsRejected() {
		final Declaration holder = new Declaration(
				"core", "Legacy", BASE + "legacy", "Legacy", null, range( 90001, 90100 ), List.of(), List.of()
		);
		assertCauses( validator.validateModule( model( holder ) ), Cause.OUTSIDE_LAYOUT );
	}

	@Test
	public void idOutsideLayoutIsRejected() {
		final Declaration declaration = logger(
				"core", "Old", "cache.access", range( 731000, 731999 ), range( 731001, 731099 ), message( "old", 90001 )
		);
		assertCauses( validator.validateModule( model( declaration ) ), Cause.OUTSIDE_LAYOUT );
	}

	@Test
	public void moduleCheckCatchesMisplacedId() {
		final Declaration declaration = logger(
				"core", "Misplaced", "cache.access", range( 731000, 731999 ), range( 731001, 731099 ), message( "stray", 731100 )
		);
		assertCauses( validator.validateModule( model( declaration ) ), Cause.MISPLACED_ID );
	}

	@Test
	public void directRangeOutsideOwnBlockIsRejected() {
		final Declaration declaration = logger( "core", "Outside", "cache.access", range( 731000, 731999 ), range( 732001, 732099 ) );
		assertCauses( validator.validateModule( model( declaration ) ), Cause.DIRECT_RANGE_OUTSIDE_BLOCK );
	}

	@Test
	public void omittedIdIsRejected() {
		final Declaration declaration = logger(
				"core", "Omitted", "cache.access", range( 731000, 731999 ), range( 731001, 731099 ), message( "implicit", null )
		);
		assertCauses( validator.validateModule( model( declaration ) ), Cause.OMITTED_ID );
	}

	@Test
	public void unsupportedSentinelIsRejected() {
		final Declaration declaration = logger(
				"core", "Sentinel", "cache.access", range( 731000, 731999 ), range( 731001, 731099 ), message( "odd", -2 )
		);
		assertCauses( validator.validateModule( model( declaration ) ), Cause.UNSUPPORTED_ID );
	}

	@Test
	public void inheritedOverloadWithSingleSourcePasses() {
		final Declaration declaration = logger(
				"core",
				"Overloads",
				"deprecation",
				range( 850000, 859999 ),
				range( 850001, 850099 ),
				message( "deprecatedSetting", "deprecatedSetting(String)", 850015 ),
				message( "deprecatedSetting", "deprecatedSetting(String, String)", INHERIT )
		);
		assertTrue( validator.validateModule( model( declaration ) ).isEmpty() );
	}

	@Test
	public void unnumberedOverloadsPass() {
		final Declaration declaration = logger(
				"core",
				"Overloads",
				"jdbc.resource.connection",
				range( 424100, 424199 ),
				range( 424101, 424199 ),
				message( "closing", "closing()", NONE ),
				message( "closing", "closing(String)", NONE )
		);
		assertTrue( validator.validateModule( model( declaration ) ).isEmpty() );
	}

	@Test
	public void duplicateNumericOverloadsAreRejected() {
		final Declaration declaration = logger(
				"core",
				"Overloads",
				"deprecation",
				range( 850000, 859999 ),
				range( 850001, 850099 ),
				message( "deprecatedSetting", "deprecatedSetting(String)", 850015 ),
				message( "deprecatedSetting", "deprecatedSetting(String, String)", 850016 )
		);
		assertCauses( validator.validateModule( model( declaration ) ), Cause.INVALID_OVERLOAD_FAMILY );
	}

	@Test
	public void inheritanceWithoutSourceIsRejected() {
		final Declaration declaration = logger(
				"core",
				"Overloads",
				"deprecation",
				range( 850000, 859999 ),
				range( 850001, 850099 ),
				message( "deprecatedSetting", "deprecatedSetting(String, String)", INHERIT )
		);
		assertCauses( validator.validateModule( model( declaration ) ), Cause.INVALID_OVERLOAD_FAMILY );
	}

	@Test
	public void mixedNumberedAndUnnumberedFamilyIsRejected() {
		final Declaration declaration = logger(
				"core",
				"Overloads",
				"deprecation",
				range( 850000, 859999 ),
				range( 850001, 850099 ),
				message( "deprecatedSetting", "deprecatedSetting(String)", 850015 ),
				message( "deprecatedSetting", "deprecatedSetting(String, String)", NONE )
		);
		assertCauses( validator.validateModule( model( declaration ) ), Cause.INVALID_OVERLOAD_FAMILY );
	}

	@Test
	public void duplicateIdAcrossModulesIsRejected() {
		final Declaration core = logger(
				"core", "DialectLogging", "dialect", range( 410000, 419999 ), range( 410001, 410099 ), message( "first", 410001 )
		);
		final Declaration community = new Declaration(
				"community",
				"CommunityDialectLogging",
				BASE + "dialect",
				"Dialects",
				PROJECT_CODE,
				null,
				List.of( range( 410001, 410199 ) ),
				List.of( message( "second", 410001 ) )
		);
		final List<LoggingDiagnostic> diagnostics = validator.validateAggregate( model( core, community ) );
		assertCause( diagnostics, Cause.DUPLICATE_ID );
		assertCause( diagnostics, Cause.OVERLAPPING_DIRECT_RANGES );
	}

	@Test
	public void sameNumberUnderDifferentMethodNamesIsRejected() {
		final Declaration declaration = logger(
				"core",
				"Same",
				"cache.access",
				range( 731000, 731999 ),
				range( 731001, 731099 ),
				message( "first", 731001 ),
				message( "second", 731001 )
		);
		assertCauses( validator.validateModule( model( declaration ) ), Cause.DUPLICATE_ID );
	}

	@Test
	public void sharedCategoryAcrossModulesPasses() {
		final Declaration core = logger(
				"core", "DialectLogging", "dialect", range( 410000, 419999 ), range( 410001, 410099 ), message( "first", 410001 )
		);
		final Declaration community = new Declaration(
				"community",
				"CommunityDialectLogging",
				BASE + "dialect",
				"Dialects",
				PROJECT_CODE,
				null,
				List.of( range( 410101, 410199 ) ),
				List.of( message( "second", 410101 ) )
		);
		final List<LoggingDiagnostic> diagnostics = validator.validateAggregate( model( core, community ) );
		assertTrue( diagnostics.isEmpty(), diagnostics::toString );
		assertTrue( validator.validateModule( model( community ) ).isEmpty() );
	}

	@Test
	public void directRangeWithoutBlockAnywhereIsRejected() {
		final Declaration community = new Declaration(
				"community",
				"CommunityDialectLogging",
				BASE + "dialect",
				"Dialects",
				PROJECT_CODE,
				null,
				List.of( range( 410101, 410199 ) ),
				List.of()
		);
		assertCauses( validator.validateAggregate( model( community ) ), Cause.MISSING_BLOCK );
	}

	@Test
	public void directRangeOutsideBlockDeclaredElsewhereIsRejected() {
		final Declaration core = logger( "core", "DialectLogging", "dialect", range( 410000, 419999 ), range( 410001, 410099 ) );
		final Declaration community = new Declaration(
				"community",
				"CommunityDialectLogging",
				BASE + "dialect",
				"Dialects",
				PROJECT_CODE,
				null,
				List.of( range( 420101, 420199 ) ),
				List.of()
		);
		assertCauses( validator.validateAggregate( model( core, community ) ), Cause.DIRECT_RANGE_OUTSIDE_BLOCK );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21498")
	public void duplicatePlainCategoryIsRejectedWithinModule() {
		final var first = holder( "core", "First", "plain", null );
		final var second = holder( "core", "Second", "plain", null );
		final var duplicate = model( first, second );
		assertCauses( validator.validateModule( duplicate ), Cause.DUPLICATE_CATEGORY );
		assertCauses( validator.validateAggregate( duplicate ), Cause.DUPLICATE_CATEGORY );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21498")
	public void projectCodeMismatchIsRejected() {
		final Declaration first = logger( "core", "First", "cache.access", range( 731000, 731999 ), range( 731001, 731099 ) );
		final Declaration second = logger( "core", "Second", "cache.eviction", range( 732000, 732999 ), range( 732001, 732099 ) );
		final Declaration stale = new Declaration(
				"c3p0",
				"Stale",
				BASE + "region",
				"Regions",
				"XYZ",
				range( 734000, 734999 ),
				List.of( range( 734001, 734099 ) ),
				List.of()
		);
		assertCauses( validator.validateModule( model( stale ) ), Cause.PROJECT_CODE_MISMATCH );
		assertCauses( validator.validateAggregate( model( stale ) ), Cause.PROJECT_CODE_MISMATCH );
		final var diagnostics = validator.validateModule( model( first, second, stale ) );
		assertCauses( diagnostics, Cause.PROJECT_CODE_MISMATCH );
		assertEquals( "Stale (c3p0)", diagnostics.get( 0 ).getOwner() );
	}

	@Test
	public void duplicateBlockIsRejected() {
		final Declaration first = holder( "core", "CacheLogging", "cache", range( 730000, 739999 ) );
		final Declaration second = holder( "jcache", "OtherCacheLogging", "cache", range( 730000, 739999 ) );
		assertCause( validator.validateAggregate( model( first, second ) ), Cause.DUPLICATE_BLOCK );
	}

	@Test
	public void missingIntermediatePathIsRejected() {
		final Declaration cache = holder( "core", "CacheLogging", "cache", range( 730000, 739999 ) );
		final Declaration results = logger( "core", "ResultsLogging", "cache.query.results", range( 733100, 733199 ), range( 733101, 733199 ) );
		final List<LoggingDiagnostic> diagnostics = validator.validateAggregate( model( cache, results ) );
		assertCauses( diagnostics, Cause.MISSING_BLOCK );
		assertEquals( BASE + "cache.query", diagnostics.get( 0 ).getOwner() );
	}

	@Test
	public void blockOutsideParentIsRejected() {
		final Declaration cache = holder( "core", "CacheLogging", "cache", range( 730000, 739999 ) );
		final Declaration access = logger( "core", "AccessLogging", "cache.access", range( 739000, 740999 ), range( 739001, 739099 ) );
		assertCause( validator.validateAggregate( model( cache, access ) ), Cause.BLOCK_OUTSIDE_PARENT );
	}

	@Test
	public void siblingBlocksSharingAnEndpointAreRejected() {
		final Declaration cache = holder( "core", "CacheLogging", "cache", range( 730000, 739999 ) );
		final Declaration access = logger( "core", "AccessLogging", "cache.access", range( 731000, 732000 ), range( 731001, 731099 ) );
		final Declaration eviction = logger( "core", "EvictionLogging", "cache.eviction", range( 732000, 732999 ), range( 732001, 732099 ) );
		assertCauses( validator.validateAggregate( model( cache, access, eviction ) ), Cause.OVERLAPPING_BLOCKS );
	}

	@Test
	public void unrelatedRootsMayNotOverlap() {
		final Declaration cache = holder( "core", "CacheLogging", "cache", range( 730000, 739999 ) );
		final Declaration metrics = new Declaration(
				"core",
				"MetricsLogging",
				"org.hibernate.session.metrics",
				"Metrics",
				PROJECT_CODE,
				range( 735000, 735999 ),
				List.of( range( 735001, 735099 ) ),
				List.of()
		);
		assertCauses( validator.validateAggregate( model( cache, metrics ) ), Cause.OVERLAPPING_BLOCKS );
	}

	@Test
	public void categoryNamesCompareByWholeSegment() {
		final Declaration cache = logger( "core", "CacheLogging", "cache", range( 730000, 734999 ), range( 730001, 730099 ) );
		final Declaration cached = logger( "core", "CachedLogging", "cached", range( 735000, 739999 ), range( 735001, 735099 ) );
		final List<LoggingDiagnostic> diagnostics = validator.validateAggregate( model( cache, cached ) );
		assertTrue( diagnostics.isEmpty(), diagnostics::toString );
	}

	@Test
	public void directRangeOverlappingChildBlockIsRejected() {
		final Declaration jdbc = logger( "core", "JdbcLogging", "jdbc", range( 420000, 429999 ), range( 421001, 421099 ) );
		final Declaration batch = logger( "core", "BatchLogging", "jdbc.batch", range( 421000, 421999 ), range( 421101, 421199 ) );
		assertCauses( validator.validateAggregate( model( jdbc, batch ) ), Cause.DIRECT_RANGE_OVERLAPS_CHILD );
	}

	@Test
	public void diagnosticsAreDeterministic() {
		final Declaration first = logger( "core", "B", "cache.access", range( 731999, 731000 ), range( 731001, 731099 ) );
		final Declaration second = logger( "core", "A", "cache.eviction", range( 732999, 732000 ), range( 732001, 732099 ) );
		assertEquals(
				describe( validator.validateModule( model( first, second ) ) ),
				describe( validator.validateModule( model( second, first ) ) )
		);
	}

	private static LoggingModel validModel() {
		return model(
				holder( "core", "CacheLogging", "cache", range( 730000, 739999 ) ),
				logger( "core", "AccessLogging", "cache.access", range( 731000, 731999 ), range( 731001, 731099 ), message( "hit", 731001 ), message( "miss", NONE ) ),
				holder( "core", "QueryCacheLogging", "cache.query", range( 733000, 733999 ) ),
				logger( "core", "ResultsLogging", "cache.query.results", range( 733100, 733199 ), range( 733101, 733199 ), message( "stale", 733101 ) ),
				logger( "jcache", "RegionLogging", "cache.region", range( 734000, 734999 ), range( 734001, 734099 ) ),
				logger( "core", "JdbcLogging", "jdbc", range( 420000, 429999 ), range( 420001, 420099 ), message( "first", 420001 ) ),
				logger( "core", "BatchLogging", "jdbc.batch", range( 421000, 421999 ), range( 421001, 421099 ) )
		);
	}

	private static LoggingModel model(Declaration... declarations) {
		return new LoggingModel( Arrays.asList( declarations ) );
	}

	private static Declaration holder(String artifact, String typeName, String category, Range block) {
		return new Declaration( artifact, typeName, BASE + category, category, null, block, List.of(), List.of() );
	}

	private static Declaration logger(
			String artifact,
			String typeName,
			String category,
			Range block,
			Range directRange,
			Message... messages) {
		return new Declaration(
				artifact,
				typeName,
				BASE + category,
				category,
				PROJECT_CODE,
				block,
				List.of( directRange ),
				Arrays.asList( messages )
		);
	}

	private static Range range(int min, int max) {
		return new Range( min, max );
	}

	private static Message message(String name, Integer id) {
		return new Message( name, name + "()", id );
	}

	private static Message message(String name, String signature, Integer id) {
		return new Message( name, signature, id );
	}

	private static void assertCause(List<LoggingDiagnostic> diagnostics, Cause cause) {
		assertTrue(
				diagnostics.stream().anyMatch( (diagnostic) -> diagnostic.getCause() == cause ),
				() -> "Expected " + cause + " in " + diagnostics
		);
	}

	private static void assertNoCause(List<LoggingDiagnostic> diagnostics, Cause cause) {
		assertTrue(
				diagnostics.stream().noneMatch( (diagnostic) -> diagnostic.getCause() == cause ),
				() -> "Unexpected " + cause + " in " + diagnostics
		);
	}

	private static void assertCauses(List<LoggingDiagnostic> diagnostics, Cause... causes) {
		final List<Cause> expected = new ArrayList<>( Arrays.asList( causes ) );
		expected.sort( null );
		final List<Cause> actual = diagnostics.stream()
				.map( LoggingDiagnostic::getCause )
				.sorted()
				.collect( Collectors.toList() );
		assertEquals( expected, actual, diagnostics::toString );
	}

	private static List<String> describe(List<LoggingDiagnostic> diagnostics) {
		return diagnostics.stream().map( LoggingDiagnostic::toString ).collect( Collectors.toList() );
	}
}
