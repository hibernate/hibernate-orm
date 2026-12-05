package org.hibernate.orm.test.type.temporal.preservation;

import java.nio.file.Path;
import java.time.OffsetTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.stream.Stream;
import java.util.Map;

import org.hibernate.MappingException;
import org.hibernate.mapping.BasicValue;
import org.hibernate.mapping.Component;
import org.hibernate.type.descriptor.converter.spi.JpaAttributeConverter;
import org.hibernate.annotations.TemporalPreservationPolicy;
import org.hibernate.boot.model.internal.TemporalPolicyResolver;
import org.hibernate.boot.model.internal.TimeZoneStorageHelper;
import org.hibernate.dialect.H2Dialect;
import org.hibernate.models.spi.MemberDetails;
import org.hibernate.orm.test.boot.models.SourceModelTestHelper;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.jboss.jandex.CompositeIndex;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hibernate.orm.test.type.temporal.preservation.TemporalPreservationRealm.entitySource;
import static org.hibernate.orm.test.type.temporal.preservation.TemporalPreservationRealm.packageSource;
import static org.hibernate.orm.test.type.temporal.preservation.TemporalPreservationRealm.imports;

/// Real declaring packages, modules and class-loader realms own their defaults.
/// Both reflection and an explicit Hibernate Models Jandex index are exercised.
///
/// @author Steve Ebersole
@RequiresDialect(H2Dialect.class)
class TemporalPreservationDeclarationTests {
	private static final String VALUE = "@TemporalPreservationPolicy(TemporalPreservationPolicy.Type.VALUE)";
	private static final String NORMALIZED = "@TemporalPreservationPolicy(TemporalPreservationPolicy.Type.NORMALIZED)";
	private static final String INLINE = "@TimeZoneRepresentation(TimeZoneRepresentation.Type.INLINE)";
	private static final String COLUMN = "@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)";
	@TempDir Path temporary;

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21087")
	void actualModuleAndPackagePrecedenceAreIsolated(boolean indexed) throws Exception {
		String[][] cases = {
				{ NORMALIZED, "", "", "", "true" },
				{ VALUE, NORMALIZED, "", "", "true" },
				{ VALUE, VALUE, NORMALIZED, "", "true" },
				{ NORMALIZED, NORMALIZED, NORMALIZED, VALUE, "false" },
				{ VALUE, "@TemporalPreservationPolicy(value=TemporalPreservationPolicy.Type.NORMALIZED, types=ZonedDateTime.class) " + VALUE, "", "", "true" },
				{ NORMALIZED + " @TemporalPreservationPolicy(value=TemporalPreservationPolicy.Type.VALUE, types=ZonedDateTime.class)", "", "", "", "false" }
		};
		for ( int i = 0; i < cases.length; i++ ) {
			var cell = cases[i];
			try ( var realm = TemporalPreservationRealm.create(
					temporary.resolve( "precedence" + i ), TemporalPreservationRealm.Kind.NAMED, cell[0],
					Map.of( "fixture.Row", entitySource( "fixture", "Row", INLINE + cell[2], cell[3] + " public ZonedDateTime stamp;" ),
							"fixture.package-info", packageSource( "fixture", cell[1] ) ) ) ) {
				var type = realm.entity( "fixture.Row" );
				assertRealm( realm, type );
				assertThat( type.getPackage().getAnnotations() ).hasSize( cell[1].isEmpty() ? 0 : 1 );
				if ( Boolean.parseBoolean( cell[4] ) ) {
					try ( var scope = open( realm, indexed, Map.of(), type ) ) {
						assertPolicy( scope, type, "stamp", ZonedDateTime.class, TemporalPreservationPolicy.Type.NORMALIZED, Map.of() );
						roundTrip( scope, type, false );
					}
				}
				else {
					assertThatThrownBy( () -> {
						try ( var ignored = open( realm, indexed, Map.of(), type ) ) {
						}
					} ).isInstanceOf( MappingException.class ).hasMessageContaining( "ZONE_ID" );
				}
			}
		}
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21087")
	void automaticAndUnnamedModulesUsePackageAndSettings(boolean indexed) throws Exception {
		for ( var kind : TemporalPreservationRealm.Kind.values() ) {
			try ( var realm = TemporalPreservationRealm.create(
					temporary.resolve( kind.name() ), kind, NORMALIZED,
					Map.of( "fixture.Row", entitySource( "fixture", "Row", INLINE, "public ZonedDateTime stamp; public OffsetTime clock;" ),
							"fixture.package-info", packageSource( "fixture", "@TemporalPreservationPolicy(value=TemporalPreservationPolicy.Type.NORMALIZED, types=OffsetTime.class)" ) ) ) ) {
				var type = realm.entity( "fixture.Row" );
				assertRealm( realm, type );
				var settings = Map.<String, Object>of(
						"hibernate.type.temporal_preservation_policy", "value",
						"hibernate.type.temporal_preservation_policy.zoned_datetime", "normalized",
						"hibernate.type.temporal_preservation_policy.offset_time", "value"
				);
				try ( var scope = open( realm, indexed, settings, type ) ) {
					assertPolicy( scope, type, "stamp", ZonedDateTime.class, TemporalPreservationPolicy.Type.NORMALIZED, settings );
					assertThat( TemporalPolicyResolver.resolve( member( scope, type, "stamp" ), ZonedDateTime.class, settings, "stamp" ).source() )
							.contains( kind == TemporalPreservationRealm.Kind.NAMED ? "module" : "hibernate.type.temporal_preservation_policy.zoned_datetime" );
					assertPolicy( scope, type, "clock", OffsetTime.class, TemporalPreservationPolicy.Type.NORMALIZED, settings );
				}
			}
		}
		try ( var realm = TemporalPreservationRealm.create(
				temporary.resolve( "settings" ), TemporalPreservationRealm.Kind.UNNAMED, "",
				Map.of( "fixture.Row", entitySource( "fixture", "Row", "", "public OffsetTime clock;" ) ) ) ) {
			var type = realm.entity( "fixture.Row" );
			var settings = Map.<String, Object>of( "hibernate.type.temporal_preservation_policy.offset_time", "normalized" );
			try ( var scope = open( realm, indexed, settings, type ) ) {
				assertPolicy( scope, type, "clock", OffsetTime.class, TemporalPreservationPolicy.Type.NORMALIZED, settings );
			}
		}
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21087")
	void declaringPackagesAndSuperclassTypesRemainSeparate(boolean indexed) throws Exception {
		var sources = Map.of(
				"declared.Parent", "package declared;" + imports() + "@MappedSuperclass public class Parent { public ZonedDateTime stamp; }",
				"declared.PropertyParent", "package declared;" + imports() + "@MappedSuperclass @Access(AccessType.PROPERTY) public class PropertyParent { private ZonedDateTime stamp; public ZonedDateTime getStamp() { return stamp; } public void setStamp(ZonedDateTime value) { stamp=value; } }",
				"owner.Child", "package owner;" + imports() + "@Entity(name=\"Child\") public class Child extends declared.Parent { @Id public int id; }",
				"owner.PropertyChild", "package owner;" + imports() + "@Entity(name=\"PropertyChild\") @Access(AccessType.PROPERTY) public class PropertyChild extends declared.PropertyParent { private int id; @Id public int getId() { return id; } public void setId(int value) { id=value; } }",
				"declared.EmbeddedStamp", "package declared;" + imports() + "@Embeddable public class EmbeddedStamp { public ZonedDateTime stamp; }",
				"owner.EmbeddedOwner", entitySource( "owner", "EmbeddedOwner", "", "@Embedded public declared.EmbeddedStamp embedded;" ),
				"declared.package-info", packageSource( "declared", NORMALIZED + INLINE ),
				"owner.package-info", packageSource( "owner", VALUE + COLUMN )
		);
		try ( var realm = TemporalPreservationRealm.create( temporary.resolve( "owners" ), TemporalPreservationRealm.Kind.NAMED, VALUE, sources ) ) {
			var child = realm.entity( "owner.Child" );
			var propertyChild = realm.entity( "owner.PropertyChild" );
			var owner = realm.entity( "owner.EmbeddedOwner" );
			try ( var scope = open( realm, indexed, Map.of(), child, propertyChild, owner ) ) {
				assertPolicy( scope, realm.entity( "declared.Parent" ), "stamp", ZonedDateTime.class, TemporalPreservationPolicy.Type.NORMALIZED, Map.of() );
				assertPolicy( scope, realm.entity( "declared.PropertyParent" ), "stamp", ZonedDateTime.class, TemporalPreservationPolicy.Type.NORMALIZED, Map.of() );
				assertPolicy( scope, realm.entity( "declared.EmbeddedStamp" ), "stamp", ZonedDateTime.class, TemporalPreservationPolicy.Type.NORMALIZED, Map.of() );
				assertThat( scope.metadata.getEntityBinding( child.getName() ).getProperty( "stamp" ).getValue().getColumnSpan() ).isEqualTo( 1 );
				assertThat( scope.metadata.getEntityBinding( propertyChild.getName() ).getProperty( "stamp" ).getValue().getColumnSpan() ).isEqualTo( 1 );
				var embedded = (Component) scope.metadata.getEntityBinding( owner.getName() ).getProperty( "embedded" ).getValue();
				assertThat( embedded.getProperty( "stamp" ).getValue().getColumnSpan() ).isEqualTo( 1 );
			}
		}
		// A superclass annotation is considered, but its package is not the declaring package.
		try ( var realm = TemporalPreservationRealm.create(
				temporary.resolve( "superclass" ), TemporalPreservationRealm.Kind.UNNAMED, "",
				Map.of( "base.Base", "package base;" + imports() + "@MappedSuperclass " + NORMALIZED + " public class Base {}",
						"base.package-info", packageSource( "base", VALUE ),
						"declared.Row", "package declared;" + imports() + "@Entity(name=\"Row\") " + INLINE + " public class Row extends base.Base { @Id public int id; public ZonedDateTime stamp; }",
						"declared.package-info", packageSource( "declared", VALUE ) ) ) ) {
			var type = realm.entity( "declared.Row" );
			try ( var scope = open( realm, indexed, Map.of(), type ) ) {
				assertPolicy( scope, type, "stamp", ZonedDateTime.class, TemporalPreservationPolicy.Type.NORMALIZED, Map.of() );
			}
		}
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21087")
	void superclassPackageCannotReplaceDeclaringPackage(boolean indexed) throws Exception {
		try ( var realm = TemporalPreservationRealm.create(
				temporary.resolve( "superclass-package" ), TemporalPreservationRealm.Kind.UNNAMED, "",
				Map.of( "base.Base", "package base;" + imports() + "@MappedSuperclass public class Base {}",
						"base.package-info", packageSource( "base", NORMALIZED ),
						"declared.Row", "package declared;" + imports() + "@Entity(name=\"Row\") " + INLINE + " public class Row extends base.Base { @Id public int id; public ZonedDateTime stamp; }",
						"declared.package-info", packageSource( "declared", VALUE ) ) ) ) {
			var type = realm.entity( "declared.Row" );
			assertThatThrownBy( () -> {
				try ( var ignored = open( realm, indexed, Map.of(), type ) ) {
				}
			} ).isInstanceOf( MappingException.class ).hasMessageContaining( "ZONE_ID" );
		}
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21087")
	void sameNamesInIndependentRealmsDoNotShareDefaults(boolean indexed) throws Exception {
		for ( boolean firstColumn : new boolean[] { true, false } ) {
			try ( var left = realm( "left" + firstColumn, firstColumn ); var right = realm( "right" + firstColumn, !firstColumn ) ) {
				var leftType = left.entity( "fixture.Row" );
				var rightType = right.entity( "fixture.Row" );
				assertThat( leftType ).isNotSameAs( rightType );
				assertThat( leftType.getPackage() ).isNotSameAs( rightType.getPackage() );
				assertThat( leftType.getModule() ).isNotSameAs( rightType.getModule() );
				var settings = Map.<String, Object>of( "hibernate.hbm2ddl.auto", "none" );
				try ( var surviving = open( right, indexed, settings, rightType ) ) {
					try ( var first = open( left, indexed, settings, leftType ) ) {
						assertLayout( first, leftType, firstColumn );
						assertLayout( surviving, rightType, !firstColumn );
					}
					assertLayout( surviving, rightType, !firstColumn );
				}
			}
		}
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21087")
	void packageAndModuleRepresentationAndAdjustmentAreIndependent(boolean indexed) throws Exception {
		for ( boolean packageOverride : new boolean[] { false, true } ) {
			try ( var realm = TemporalPreservationRealm.create(
					temporary.resolve( "representation" + packageOverride ), TemporalPreservationRealm.Kind.NAMED,
					packageOverride ? INLINE + NORMALIZED : COLUMN + VALUE,
					Map.of( "fixture.Row", entitySource( "fixture", "Row", "", "public ZonedDateTime stamp;" ),
							"fixture.package-info", packageSource( "fixture", packageOverride ? COLUMN + VALUE : "" ) ) ) ) {
				var type = realm.entity( "fixture.Row" );
				try ( var scope = open( realm, indexed, Map.of(), type ) ) {
					assertLayout( scope, type, true );
					roundTrip( scope, type, true );
				}
			}
		}
		try ( var realm = TemporalPreservationRealm.create(
				temporary.resolve( "adjustment" ), TemporalPreservationRealm.Kind.NAMED, "@TimeZoneAdjustment(\"UTC\")" + NORMALIZED,
				Map.of( "fixture.Row", entitySource( "fixture", "Row", INLINE, "public ZonedDateTime stamp; @TimeZoneAdjustment(TimeZoneAdjustment.NONE) public ZonedDateTime cancelled;" ) ) ) ) {
			var type = realm.entity( "fixture.Row" );
			try ( var scope = open( realm, indexed, Map.of(), type ) ) {
				assertThat( TimeZoneStorageHelper.resolveTimeZoneAdjustment( member( scope, type, "stamp" ) ) ).isEqualTo( ZoneId.of( "UTC" ) );
				assertThat( TimeZoneStorageHelper.resolveTimeZoneAdjustment( member( scope, type, "cancelled" ) ) ).isNull();
				assertPolicy( scope, type, "cancelled", ZonedDateTime.class, TemporalPreservationPolicy.Type.NORMALIZED, Map.of() );
			}
		}
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21087")
	void malformedFartherDeclarationsAreNotHidden(boolean indexed) throws Exception {
		String[] malformed = {
				VALUE + NORMALIZED,
				"@TemporalPreservationPolicy(value=TemporalPreservationPolicy.Type.VALUE, types=String.class)",
				"@TemporalPreservationPolicy(value=TemporalPreservationPolicy.Type.VALUE, types=ZonedDateTime.class) @TemporalPreservationPolicy(value=TemporalPreservationPolicy.Type.NORMALIZED, types=ZonedDateTime.class)"
		};
		for ( int i = 0; i < malformed.length; i++ ) {
			try ( var realm = TemporalPreservationRealm.create(
					temporary.resolve( "malformed" + i ), TemporalPreservationRealm.Kind.NAMED, malformed[i],
					Map.of( "fixture.Row", entitySource( "fixture", "Row", INLINE, NORMALIZED + " public ZonedDateTime stamp;" ) ) ) ) {
				var type = realm.entity( "fixture.Row" );
				assertThatThrownBy( () -> {
					try ( var ignored = open( realm, indexed, Map.of(), type ) ) {
					}
				} ).isInstanceOf( MappingException.class ).hasMessageContaining( "Invalid @TemporalPreservationPolicy" ).hasMessageContaining( "module" );
				try ( var ignored = open( realm, indexed, Map.of( "hibernate.type.temporal_preservation", false ), type ) ) {
				}
			}
		}
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21087")
	void packageAndModuleAdjustmentDefaultsDoNotApplyToConverters(boolean indexed) throws Exception {
		for ( boolean packageDefault : new boolean[] { false, true } ) {
			var adjustment = "@TimeZoneAdjustment(\"UTC\")";
			try ( var realm = TemporalPreservationRealm.create(
					temporary.resolve( "converted-adjustment" + packageDefault ), TemporalPreservationRealm.Kind.NAMED,
					packageDefault ? "" : adjustment,
					Map.of( "fixture.Row", entitySource( "fixture", "Row", "", "@Convert(converter=Parsed.class) public String stamp;" ),
							"fixture.Parsed", "package fixture;" + imports() + " public class Parsed implements AttributeConverter<String,OffsetDateTime> { public OffsetDateTime convertToDatabaseColumn(String value) { return value == null ? null : OffsetDateTime.parse(value); } public String convertToEntityAttribute(OffsetDateTime value) { return value == null ? null : value.toString(); } }",
							"fixture.package-info", packageSource( "fixture", packageDefault ? adjustment : "" ) ) ) ) {
				var type = realm.entity( "fixture.Row" );
				try ( var scope = open( realm, indexed, Map.of(), type ) ) {
					var value = (BasicValue) scope.metadata.getEntityBinding( type.getName() ).getProperty( "stamp" ).getValue();
					assertThat( value.resolve().getValueConverter() ).isInstanceOf( JpaAttributeConverter.class );
					var row = type.getConstructor().newInstance();
					type.getField( "id" ).set( row, 1 );
					var stamp = "2026-07-01T12:00+05:30";
					type.getField( "stamp" ).set( row, stamp );
					scope.factory.inTransaction( session -> session.persist( row ) );
					scope.sql.clear();
					scope.factory.inTransaction( session -> {
						try {
							assertThat( type.getField( "stamp" ).get( session.find( type, 1 ) ) ).isEqualTo( stamp );
						}
						catch (ReflectiveOperationException failure) {
							throw new AssertionError( failure );
						}
					} );
					assertThat( scope.sql.getSqlQueries() ).anyMatch( sql -> sql.startsWith( "select " ) );
				}
			}
		}
	}

	private TemporalPreservationRealm realm(String name, boolean column) throws Exception {
		return TemporalPreservationRealm.create( temporary.resolve( name ), TemporalPreservationRealm.Kind.NAMED,
				column ? VALUE + COLUMN : NORMALIZED + INLINE,
				Map.of( "fixture.Row", entitySource( "fixture", "Row", "", "public ZonedDateTime stamp;" ) ) );
	}

	private static void assertRealm(TemporalPreservationRealm realm, Class<?> type) {
		assertThat( type.getClassLoader() ).isSameAs( realm.loader ).isNotSameAs( TemporalPreservationDeclarationTests.class.getClassLoader() );
		assertThat( type.getModule() ).isSameAs( realm.module );
		assertThat( realm.module.isNamed() ).isEqualTo( realm.kind != TemporalPreservationRealm.Kind.UNNAMED );
		if ( realm.module.isNamed() ) {
			assertThat( realm.module.getName() ).isEqualTo( "temporal.fixture" );
			assertThat( realm.module.getDescriptor().isAutomatic() ).isEqualTo( realm.kind == TemporalPreservationRealm.Kind.AUTOMATIC );
		}
	}

	private static TemporalPreservationTestScope open(TemporalPreservationRealm realm, boolean indexed, Map<String, ?> overrides, Class<?>... types) throws Exception {
		var settings = new HashMap<String, Object>( overrides );
		settings.put( "hibernate.classLoaders", List.of( realm.loader ) );
		if ( indexed ) {
			settings.put( "hibernate.models.jandex.index", CompositeIndex.create( SourceModelTestHelper.buildJandexIndex( types ), realm.index() ) );
		}
		var original = Thread.currentThread().getContextClassLoader();
		Thread.currentThread().setContextClassLoader( realm.loader );
		try {
			var scope = new TemporalPreservationTestScope( settings, types );
			try {
				assertThat( scope.models.getClass().getSimpleName() ).isEqualTo( indexed ? "JandexModelsContextImpl" : "BasicModelsContextImpl" );
				return scope;
			}
			catch (RuntimeException | Error failure) {
				scope.close();
				throw failure;
			}
		}
		finally {
			Thread.currentThread().setContextClassLoader( original );
		}
	}

	private static MemberDetails member(TemporalPreservationTestScope scope, Class<?> type, String name) {
		var details = scope.models.getClassDetailsRegistry().resolveClassDetails( type.getName() );
		return Stream.concat( details.getFields().stream(), details.getMethods().stream() )
				.filter( member -> name.equals( member.resolveAttributeName() ) ).findFirst().orElseThrow();
	}

	private static void assertPolicy(TemporalPreservationTestScope scope, Class<?> type, String name, Class<?> javaType, TemporalPreservationPolicy.Type expected, Map<String, ?> settings) {
		assertThat( TemporalPolicyResolver.resolve( member( scope, type, name ), javaType, settings, type.getName() + "." + name ).policy() ).isEqualTo( expected );
	}

	private static void assertLayout(TemporalPreservationTestScope scope, Class<?> type, boolean column) {
		assertThat( scope.metadata.getEntityBinding( type.getName() ).getProperty( "stamp" ).getValue().getColumnSpan() ).isEqualTo( column ? 2 : 1 );
	}

	private static void roundTrip(TemporalPreservationTestScope scope, Class<?> type, boolean column) throws Exception {
		var original = ZonedDateTime.parse( "2026-07-01T12:00+02:00[Europe/Paris]" );
		var row = type.getConstructor().newInstance();
		type.getField( "id" ).set( row, 1 );
		type.getField( "stamp" ).set( row, original );
		scope.factory.inTransaction( session -> session.persist( row ) );
		scope.sql.clear();
		scope.factory.inTransaction( session -> {
			try {
				var loaded = (ZonedDateTime) type.getField( "stamp" ).get( session.find( type, 1 ) );
				assertThat( loaded.toInstant() ).isEqualTo( original.toInstant() );
				if ( column ) {
					assertThat( loaded ).isEqualTo( original );
				}
			}
			catch (ReflectiveOperationException failure) {
				throw new AssertionError( failure );
			}
		} );
		assertThat( scope.sql.getSqlQueries() ).anyMatch( sql -> sql.startsWith( "select " ) );
	}
}
