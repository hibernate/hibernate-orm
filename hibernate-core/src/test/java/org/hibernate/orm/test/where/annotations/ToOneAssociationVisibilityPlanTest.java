package org.hibernate.orm.test.where.annotations;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.function.Supplier;

import org.hibernate.Hibernate;
import org.hibernate.ScrollMode;
import org.hibernate.annotations.FetchMode;
import org.hibernate.annotations.FetchProfile;
import org.hibernate.annotations.Filter;
import org.hibernate.annotations.FilterDef;
import org.hibernate.annotations.ParamDef;
import org.hibernate.annotations.SQLRestriction;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;

import static org.assertj.core.api.Assertions.assertThat;

@DomainModel(annotatedClasses = { ToOneAssociationVisibilityPlanTest.Target.class,
		ToOneAssociationVisibilityPlanTest.Detail.class,
		ToOneAssociationVisibilityPlanTest.IdOwner.class, ToOneAssociationVisibilityPlanTest.CodeOwner.class })
@SessionFactory(useCollectingStatementInspector = true)
class ToOneAssociationVisibilityPlanTest {
	@BeforeEach
	void prepare(SessionFactoryScope scope) {
		UpperBound.value.set( 8L );
		scope.inTransaction( session -> {
			for ( long id = 1; id <= 8; id++ ) {
				final var target = new Target();
				target.id = id;
				target.code = "code" + id;
				target.segment = (int) (id % 2);
				target.stamp = new Date( id % 2 * 1000 );
				session.persist( target );
				final var idOwner = new IdOwner();
				idOwner.id = id;
				idOwner.target = target;
				session.persist( idOwner );
				final var codeOwner = new CodeOwner();
				codeOwner.id = id;
				codeOwner.target = target;
				session.persist( codeOwner );
			}
		} );
	}

	@AfterEach
	void cleanup(SessionFactoryScope scope) {
		UpperBound.value.remove();
		scope.getSessionFactory().getSchemaManager().truncate();
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void streamRespectsAssociationFilters(boolean uniqueKey, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.enableFilter( "visibilitySegments" ).setParameterList( "segments", List.of( 0 ) );
			try ( var stream = session.createNativeQuery( sql( uniqueKey ), type( uniqueKey ) ).getResultStream() ) {
				assertThat( stream.peek( owner -> assertThat( owner.target() != null ).isEqualTo( owner.id % 2 == 0 ) ).count() )
						.isEqualTo( 8 );
			}
		} );
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void unusedFilterArgumentsDoNotAffectVisibility(boolean uniqueKey, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.enableFilter( "visibilitySegments" ).setParameterList( "segments", List.of( 0, 1 ) );
			final var unused = session.enableFilter( "visibilityUnused" ).setParameter( "value", 0 );
			try ( var rows = session.createNativeQuery( sql( uniqueKey ), type( uniqueKey ) ).scroll( ScrollMode.FORWARD_ONLY ) ) {
				for ( int id = 1; id <= 8; id++ ) {
					unused.setParameter( "value", id );
					assertThat( rows.next() ).isTrue();
					assertThat( rows.get().target() ).isNotNull();
				}
			}
		} );
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void scrollingDetectsMutableScalarsAndResolvedArguments(boolean uniqueKey, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var stamp = new Date( 0 );
			session.enableFilter( "visibilityStamp" ).setParameter( "stamp", stamp );
			session.enableFilter( "visibilityResolvedLimit" );
			try ( var rows = session.createNativeQuery( sql( uniqueKey ), type( uniqueKey ) ).scroll( ScrollMode.FORWARD_ONLY ) ) {
				for ( int id = 1; id <= 8; id++ ) {
					if ( id == 3 ) {
						stamp.setTime( 1000 );
					}
					else if ( id == 5 ) {
						UpperBound.value.set( 4L );
					}
					else if ( id == 7 ) {
						UpperBound.value.set( 8L );
					}
					assertThat( rows.next() ).isTrue();
					assertThat( rows.get().target() != null ).isEqualTo( id == 2 || id == 3 || id == 7 );
				}
			}
		} );
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void listExecutionsUseCurrentFilterParameters(boolean uniqueKey, SessionFactoryScope scope) {
		for ( int segment : new int[] { 0, 1, 0 } ) {
			scope.inTransaction( session -> {
				session.enableFilter( "visibilitySegments" ).setParameterList( "segments", List.of( segment ) );
				final var owners = session.createNativeQuery( sql( uniqueKey ), type( uniqueKey ) ).getResultList();
				assertThat( owners ).hasSize( 8 );
				for ( Owner owner : owners ) {
					assertThat( owner.target() != null ).isEqualTo( owner.id % 2 == segment );
				}
			} );
		}
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21021")
	void scrollingDetectsListChangesAndFilterEnablement(boolean uniqueKey, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var segments = new ArrayList<>( List.of( 1 ) );
			final var filter = session.enableFilter( "visibilitySegments" ).setParameterList( "segments", segments );
			try ( var rows = session.createNativeQuery( sql( uniqueKey ), type( uniqueKey ) ).scroll( ScrollMode.FORWARD_ONLY ) ) {
				for ( int id = 1; id <= 8; id++ ) {
					if ( id == 3 ) {
						segments.set( 0, 0 );
						filter.setParameterList( "segments", segments );
					}
					else if ( id == 5 ) {
						segments.add( 1 );
						filter.setParameterList( "segments", segments );
					}
					else if ( id == 7 ) {
						session.enableFilter( "visibilityLimit" ).setParameter( "upper", 6L );
					}
					else if ( id == 8 ) {
						session.disableFilter( "visibilityLimit" );
					}
					assertThat( rows.next() ).isTrue();
					assertThat( rows.get().target() != null ).isEqualTo( segments.contains( id % 2 ) && id != 7 );
				}
				assertThat( rows.next() ).isFalse();
			}
		} );
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void scrollingDetectsTargetFiltersAndScalarParameters(boolean uniqueKey, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.enableFilter( "visibilitySegments" ).setParameterList( "segments", List.of( 0, 1 ) );
			final var limit = session.enableFilter( "visibilityLimit" ).setParameter( "upper", 8L );
			try ( var rows = session.createNativeQuery( sql( uniqueKey ), type( uniqueKey ) ).scroll( ScrollMode.FORWARD_ONLY ) ) {
				for ( int id = 1; id <= 8; id++ ) {
					if ( id == 3 ) {
						limit.setParameter( "upper", 2L );
					}
					else if ( id == 5 ) {
						limit.setParameter( "upper", 8L );
						session.enableFilter( "visibilityTarget" );
					}
					else if ( id == 7 ) {
						session.disableFilter( "visibilityTarget" );
					}
					assertThat( rows.next() ).isTrue();
					assertThat( rows.get().target() != null ).isEqualTo( id <= 2 || id == 6 || id >= 7 );
				}
			}
		} );
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void scrollingDetectsFetchProfiles(boolean uniqueKey, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.enableFilter( "visibilitySegments" ).setParameterList( "segments", List.of( 0, 1 ) );
			try ( var rows = session.createNativeQuery( sql( uniqueKey ), type( uniqueKey ) ).scroll( ScrollMode.FORWARD_ONLY ) ) {
				for ( int id = 1; id <= 8; id++ ) {
					if ( id == 3 ) {
						session.enableFetchProfile( "visibilityDetails" );
					}
					else if ( id == 5 ) {
						session.disableFetchProfile( "visibilityDetails" );
					}
					assertThat( rows.next() ).isTrue();
					assertThat( Hibernate.isInitialized( rows.get().target().details ) ).isEqualTo( id == 3 || id == 4 );
				}
			}
		} );
	}

	@Test
	void nativeQueryLoadsARepeatedUniqueKeyOnce(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			for ( long id = 9; id <= 14; id++ ) {
				final var owner = new CodeOwner();
				owner.id = id;
				owner.target = session.find( Target.class, id <= 11 ? 2L : 1L );
				session.persist( owner );
			}
		} );
		scope.inTransaction( session -> {
			session.enableFilter( "visibilitySegments" ).setParameterList( "segments", List.of( 0 ) );
			final var inspector = scope.getCollectingStatementInspector();
			inspector.clear();
			final var owners = session.createNativeQuery(
					"select * from visibility_code_owner where id > 8 order by id", CodeOwner.class ).getResultList();
			assertThat( owners ).hasSize( 6 );
			for ( var owner : owners ) {
				if ( owner.id <= 11 ) {
					assertThat( owner.target.id ).isEqualTo( 2L );
					assertThat( owner.target ).isSameAs( owners.get( 0 ).target );
				}
				else {
					assertThat( owner.target ).isNull();
				}
			}
			// The owners, then one select for the visible target and one for the hidden target
			assertThat( inspector.getSqlQueries() ).hasSize( 3 );
		} );
	}

	private static String sql(boolean uniqueKey) {
		return "select * from " + (uniqueKey ? "visibility_code_owner" : "visibility_id_owner") + " order by id";
	}

	private static Class<? extends Owner> type(boolean uniqueKey) {
		return uniqueKey ? CodeOwner.class : IdOwner.class;
	}

	@Entity(name = "VisibilityTarget")
	@Table(name = "visibility_target")
	@FilterDef(name = "visibilitySegments", defaultCondition = "`segment` in (:segments)", parameters = @ParamDef(name = "segments", type = Integer.class))
	@FilterDef(name = "visibilityLimit", defaultCondition = "id <= :upper", parameters = @ParamDef(name = "upper", type = Long.class))
	@FilterDef(name = "visibilityTarget", defaultCondition = "`segment` = 0", applyToLoadByKey = true)
	@FilterDef(name = "visibilityStamp", defaultCondition = "stamp = :stamp", parameters = @ParamDef(name = "stamp", type = Date.class))
	@FilterDef(name = "visibilityResolvedLimit", defaultCondition = "id <= :upper",
			parameters = @ParamDef(name = "upper", type = Long.class, resolver = UpperBound.class))
	@FilterDef(name = "visibilityUnused", parameters = @ParamDef(name = "value", type = Integer.class))
	@Filter(name = "visibilityTarget")
	@FetchProfile(name = "visibilityDetails", fetchOverrides = @FetchProfile.FetchOverride(
			entity = Target.class, association = "details", mode = FetchMode.JOIN))
	static class Target {
		@Id Long id;
		@Column(unique = true) String code;
		@Column(name = "`segment`") int segment;
		Date stamp;
		@OneToMany(mappedBy = "target") List<Detail> details = new ArrayList<>();
	}

	@Entity(name = "VisibilityDetail")
	@Table(name = "visibility_detail")
	static class Detail {
		@Id Long id;
		@ManyToOne(fetch = FetchType.LAZY) Target target;
	}

	public static class UpperBound implements Supplier<Long> {
		static final ThreadLocal<Long> value = new ThreadLocal<>();
		@Override
		public Long get() {
			return value.get();
		}
	}

	@MappedSuperclass
	abstract static class Owner {
		@Id Long id;
		abstract Target target();
	}

	@Entity(name = "VisibilityIdOwner")
	@Table(name = "visibility_id_owner")
	static class IdOwner extends Owner {
		@ManyToOne(fetch = FetchType.LAZY)
		@SQLRestriction("id > 0")
		@Filter(name = "visibilitySegments")
		@Filter(name = "visibilityLimit")
		@Filter(name = "visibilityStamp")
		@Filter(name = "visibilityResolvedLimit")
		Target target;
		@Override
		Target target() { return target; }
	}

	@Entity(name = "VisibilityCodeOwner")
	@Table(name = "visibility_code_owner")
	static class CodeOwner extends Owner {
		@ManyToOne(fetch = FetchType.LAZY)
		@JoinColumn(name = "target_code", referencedColumnName = "code")
		@SQLRestriction("id > 0")
		@Filter(name = "visibilitySegments")
		@Filter(name = "visibilityLimit")
		@Filter(name = "visibilityStamp")
		@Filter(name = "visibilityResolvedLimit")
		Target target;
		@Override
		Target target() { return target; }
	}
}
