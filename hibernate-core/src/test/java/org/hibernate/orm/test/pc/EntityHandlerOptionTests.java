package org.hibernate.orm.test.pc;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityAgent;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.CacheMode;
import org.hibernate.FlushMode;
import org.hibernate.HibernateException;
import org.hibernate.Interceptor;
import org.hibernate.ReadOnlyMode;
import org.hibernate.SessionCreationOption;
import org.hibernate.SessionCreationOption.PreferredFetchMethod;
import org.hibernate.annotations.Filter;
import org.hibernate.annotations.FilterDef;
import org.hibernate.annotations.ParamDef;
import org.hibernate.annotations.TenantId;
import org.hibernate.engine.spi.SessionImplementor;
import org.hibernate.engine.spi.StatelessSessionImplementor;
import org.hibernate.testing.jdbc.CollectingStatementObserver;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.type.Type;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * @author Steve Ebersole
 */
@ServiceRegistry
public class EntityHandlerOptionTests {
	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21361")
	@DomainModel(annotatedClasses = EntityHandlerOptionTests.TestEntity.class)
	@SessionFactory
	void testHibernateFlushModeOption(SessionFactoryScope factoryScope) {
		try ( var session = factoryScope.getSessionFactory().openSession() ) {
			for ( var flushMode : FlushMode.values() ) {
				session.addOption( flushMode );
				assertThat( session.getHibernateFlushMode() ).isEqualTo( flushMode );
				assertThat( session.getOptions() ).filteredOn( FlushMode.class::isInstance )
						.containsExactly( flushMode );
				assertThat( session.getLoadQueryInfluencers().getCustomOption( FlushMode.class ) ).isNull();
			}
		}
	}

	@Test
	@DomainModel(annotatedClasses = EntityHandlerOptionTests.TestEntity.class)
	@SessionFactory
	void testCustomOptionsSession(SessionFactoryScope factoryScope) {
		var sf = factoryScope.getSessionFactory();
		var initial = new CustomOption( "initial" );
		var replacement = new CustomOption( "replacement" );
		var creationOnly = new CreationOnlyOption();

		try ( var session = sf.createEntityManager();
				var other = sf.createEntityManager( initial, creationOnly ) ) {
			var influencers = session.unwrap( SessionImplementor.class ).getLoadQueryInfluencers();
			var otherInfluencers = other.unwrap( SessionImplementor.class ).getLoadQueryInfluencers();
			assertThat( influencers.getCustomOption( CustomOption.class ) ).isNull();
			assertThat( other.getOptions() ).contains( initial );

			session.addOption( initial );
			assertThat( influencers.getCustomOption( CustomOption.class ) ).isSameAs( initial );
			session.addOption( replacement );
			assertThat( influencers.getCustomOption( CustomOption.class ) ).isSameAs( replacement );
			assertThat( session.getOptions() ).contains( replacement ).doesNotContain( initial );
			session.getOptions().clear();
			assertThat( session.getOptions() ).contains( replacement );

			assertThat( otherInfluencers.getCustomOption( CustomOption.class ) ).isSameAs( initial );
			other.addOption( replacement );
			assertThat( otherInfluencers.getCustomOption( CustomOption.class ) ).isSameAs( replacement );
			assertThat( otherInfluencers.getCustomOption( CreationOnlyOption.class ) ).isSameAs( creationOnly );
			assertThat( other.getOptions() ).contains( replacement ).doesNotContain( initial );

			session.addOption( CacheMode.IGNORE );
			assertThat( session.getCacheMode() ).isEqualTo( CacheMode.IGNORE );
			assertThat( influencers.getCustomOption( CacheMode.class ) ).isNull();
			assertThat( influencers.getCustomOption( EntityManager.Option.class ) ).isSameAs( replacement );
		}
	}

	@Test
	@DomainModel(annotatedClasses = EntityHandlerOptionTests.TestEntity.class)
	@SessionFactory
	void testCustomOptionsStateless(SessionFactoryScope factoryScope) {
		var sf = factoryScope.getSessionFactory();
		var initial = new CustomOption( "initial" );
		var replacement = new CustomOption( "replacement" );
		var creationOnly = new CreationOnlyOption();

		try ( var session = sf.createEntityAgent();
				var other = sf.createEntityAgent( initial, creationOnly ) ) {
			var influencers = session.unwrap( StatelessSessionImplementor.class ).getLoadQueryInfluencers();
			var otherInfluencers = other.unwrap( StatelessSessionImplementor.class ).getLoadQueryInfluencers();
			assertThat( influencers.getCustomOption( CustomOption.class ) ).isNull();
			assertThat( other.getOptions() ).contains( initial );

			session.addOption( initial );
			assertThat( influencers.getCustomOption( CustomOption.class ) ).isSameAs( initial );
			session.addOption( replacement );
			assertThat( influencers.getCustomOption( CustomOption.class ) ).isSameAs( replacement );
			assertThat( session.getOptions() ).contains( replacement ).doesNotContain( initial );
			session.getOptions().clear();
			assertThat( session.getOptions() ).contains( replacement );

			assertThat( otherInfluencers.getCustomOption( CustomOption.class ) ).isSameAs( initial );
			other.addOption( replacement );
			assertThat( otherInfluencers.getCustomOption( CustomOption.class ) ).isSameAs( replacement );
			assertThat( otherInfluencers.getCustomOption( CreationOnlyOption.class ) ).isSameAs( creationOnly );
			assertThat( other.getOptions() ).contains( replacement ).doesNotContain( initial );

			session.addOption( CacheMode.IGNORE );
			assertThat( session.getCacheMode() ).isEqualTo( CacheMode.IGNORE );
			assertThat( influencers.getCustomOption( CacheMode.class ) ).isNull();
			assertThat( influencers.getCustomOption( EntityAgent.Option.class ) ).isSameAs( replacement );
		}
	}

	private record CustomOption(String value) implements EntityManager.Option, EntityAgent.Option {
	}

	private record CreationOnlyOption() implements EntityManager.CreationOption, EntityAgent.CreationOption {
	}

	@Test
	@DomainModel(annotatedClasses = EntityHandlerOptionTests.TestEntity.class)
	@SessionFactory
	void testReadOnlyModeSession(SessionFactoryScope factoryScope) {
		var sf = factoryScope.getSessionFactory();

		try (var em = sf.createEntityManager()) {
			assertThat(em.isDefaultReadOnly()).isFalse();
		}

		try (var em = sf.createEntityManager( ReadOnlyMode.READ_ONLY )) {
			assertThat(em.isDefaultReadOnly()).isTrue();
		}

		try (var em = sf.createEntityManager()) {
			assertThat(em.isDefaultReadOnly()).isFalse();
			em.addOption( ReadOnlyMode.READ_ONLY );
			assertThat(em.isDefaultReadOnly()).isTrue();
		}
	}

	@Test
	@DomainModel(annotatedClasses = EntityHandlerOptionTests.TestEntity.class)
	@SessionFactory
	void testFetchBatchSizeSession(SessionFactoryScope factoryScope) {
		var sf = factoryScope.getSessionFactory();
		final int defaultBatchFetchSize = sf.getSessionFactoryOptions().getDefaultBatchFetchSize();

		try (var em = sf.createEntityManager()) {
			assertThat( em.getFetchBatchSize() ).isEqualTo( defaultBatchFetchSize );
		}

		try (var em = sf.createEntityManager( new SessionCreationOption.FetchBatchSize( 10 ) )) {
			assertThat( em.getFetchBatchSize() ).isEqualTo( 10 );
		}
	}

	@Test
	@DomainModel(annotatedClasses = EntityHandlerOptionTests.TestEntity.class)
	@SessionFactory
	void testJdbcBatchSizeSession(SessionFactoryScope factoryScope) {
		var sf = factoryScope.getSessionFactory();

		try (var em = sf.createEntityManager()) {
			assertThat( em.getJdbcBatchSize() ).isNull();
		}

		try (var em = sf.createEntityManager( new SessionCreationOption.JdbcBatchSize( 10 ) )) {
			assertThat( em.getJdbcBatchSize() ).isEqualTo( 10 );
			assertThat( em.unwrap( SessionImplementor.class ).getConfiguredJdbcBatchSize() ).isEqualTo( 10 );
		}
	}

	@Test
	@DomainModel(annotatedClasses = EntityHandlerOptionTests.TestEntity.class)
	@SessionFactory
	void testFetchBatchSizeStateless(SessionFactoryScope factoryScope) {
		var sf = factoryScope.getSessionFactory();
		final int defaultBatchFetchSize = sf.getSessionFactoryOptions().getDefaultBatchFetchSize();

		try (var em = sf.createEntityAgent()) {
			assertThat( em.unwrap( StatelessSessionImplementor.class ).getLoadQueryInfluencers().getBatchSize() )
					.isEqualTo( defaultBatchFetchSize );
		}
	}

	@Test
	@DomainModel(annotatedClasses = EntityHandlerOptionTests.TestEntity.class)
	@SessionFactory
	void testCacheModeSession(SessionFactoryScope factoryScope) {
		var sf = factoryScope.getSessionFactory();

		try (var em = sf.createEntityManager()) {
			assertThat(em.getCacheMode()).isEqualTo( CacheMode.NORMAL );
		}

		try (var em = sf.createEntityManager( CacheMode.IGNORE )) {
			assertThat(em.getCacheMode()).isEqualTo( CacheMode.IGNORE );
		}

		try (var em = sf.createEntityManager()) {
			em.addOption( CacheMode.IGNORE );
			assertThat(em.getCacheMode()).isEqualTo( CacheMode.IGNORE );
		}
	}

	@Test
	@DomainModel(annotatedClasses = EntityHandlerOptionTests.TestEntity.class)
	@SessionFactory
	void testCacheModeStateless(SessionFactoryScope factoryScope) {
		var sf = factoryScope.getSessionFactory();

		try (var em = sf.createEntityAgent()) {
			assertThat(em.getCacheMode()).isEqualTo( CacheMode.NORMAL );
		}

		try (var em = sf.createEntityAgent( CacheMode.IGNORE )) {
			assertThat(em.getCacheMode()).isEqualTo( CacheMode.IGNORE );
		}

		try (var em = sf.createEntityAgent()) {
			em.addOption( CacheMode.IGNORE );
			assertThat(em.getCacheMode()).isEqualTo( CacheMode.IGNORE );
		}
	}

	@Test
	@DomainModel(annotatedClasses = EntityHandlerOptionTests.TestEntity.class)
	@SessionFactory
	void testSubselectFetchModeSession(SessionFactoryScope factoryScope) {
		var sf = factoryScope.getSessionFactory();

		try (var em = sf.createEntityManager()) {
			assertThat(em.isSubselectFetchingEnabled()).isFalse();
		}

		try (var em = sf.createEntityManager( PreferredFetchMethod.BY_SUBQUERY )) {
			assertThat(em.isSubselectFetchingEnabled()).isTrue();
		}
	}

	@Test
	@DomainModel(annotatedClasses = EntityHandlerOptionTests.TestEntity.class)
	@SessionFactory
	void testEnabledFilterSession(SessionFactoryScope factoryScope) {
		var sf = factoryScope.getSessionFactory();

		try {
			sf.inTransaction( session -> {
				session.persist( new TestEntity( 1, "included" ) );
				session.persist( new TestEntity( 2, "excluded" ) );
			} );

			try (var em = sf.createEntityManager(
					new SessionCreationOption.EnabledFilter( "nameFilter", Map.of( "name", (Object) "included" ) ) ) ) {
				assertThat( em.getEnabledFilter( "nameFilter" ).getParameterValue( "name" ) ).isEqualTo( "included" );
				assertThat( em.createSelectionQuery( "from TestEntity", TestEntity.class ).getResultList() )
						.extracting( "name" )
						.containsExactly( "included" );
			}
		}
		finally {
			factoryScope.dropData();
		}
	}

	@Test
	@DomainModel(annotatedClasses = EntityHandlerOptionTests.TestEntity.class)
	@SessionFactory
	void testEnabledFilterStateless(SessionFactoryScope factoryScope) {
		var sf = factoryScope.getSessionFactory();

		try {
			sf.inTransaction( session -> {
				session.persist( new TestEntity( 1, "included" ) );
				session.persist( new TestEntity( 2, "excluded" ) );
			} );

			try (var em = sf.createEntityAgent(
					new SessionCreationOption.EnabledFilter( "nameFilter", Map.of( "name", (Object) "included" ) ) ) ) {
				assertThat( em.getEnabledFilter( "nameFilter" ).getParameterValue( "name" ) ).isEqualTo( "included" );
				assertThat( em.createSelectionQuery( "from TestEntity", TestEntity.class ).getResultList() )
						.extracting( "name" )
						.containsExactly( "included" );
			}
		}
		finally {
			factoryScope.dropData();
		}
	}

	@Test
	@DomainModel(annotatedClasses = EntityHandlerOptionTests.TestEntity.class)
	@SessionFactory
	void testEffectiveInstantSession(SessionFactoryScope factoryScope) {
		var sf = factoryScope.getSessionFactory();

		try (var em = sf.createEntityManager()) {
			assertThat( em.unwrap( SessionImplementor.class ).getLoadQueryInfluencers().getTemporalIdentifier() ).isNull();
		}

		try (var em = sf.createEntityManager(new SessionCreationOption.EffectiveAt( Instant.now()))) {
			assertThat( em.unwrap( SessionImplementor.class ).getLoadQueryInfluencers().getTemporalIdentifier() ).isNotNull();
		}
	}

	@Test
	@DomainModel(annotatedClasses = EntityHandlerOptionTests.TestEntity.class)
	@SessionFactory
	void testEffectiveInstantStateless(SessionFactoryScope factoryScope) {
		var sf = factoryScope.getSessionFactory();

		try (var em = sf.createEntityAgent()) {
			assertThat( em.unwrap( StatelessSessionImplementor.class ).getLoadQueryInfluencers().getTemporalIdentifier() ).isNull();
		}

		try (var em = sf.createEntityAgent(new SessionCreationOption.EffectiveAt( Instant.now()))) {
			assertThat( em.unwrap( StatelessSessionImplementor.class ).getLoadQueryInfluencers().getTemporalIdentifier() ).isNotNull();
		}
	}

	@Test
	@DomainModel(annotatedClasses = EntityHandlerOptionTests.TestEntity.class)
	@SessionFactory
	void testEffectiveChangesetSession(SessionFactoryScope factoryScope) {
		var sf = factoryScope.getSessionFactory();

		try (var em = sf.createEntityManager()) {
			assertThat( em.unwrap( SessionImplementor.class ).getLoadQueryInfluencers().getTemporalIdentifier() ).isNull();
		}

		try (var em = sf.createEntityManager(new SessionCreationOption.EffectiveChangeset( 123))) {
			assertThat( em.unwrap( SessionImplementor.class ).getLoadQueryInfluencers().getTemporalIdentifier() ).isNotNull();
		}
	}

	@Test
	@DomainModel(annotatedClasses = EntityHandlerOptionTests.TestEntity.class)
	@SessionFactory
	void testEffectiveChangesetStateless(SessionFactoryScope factoryScope) {
		var sf = factoryScope.getSessionFactory();

		try (var em = sf.createEntityAgent()) {
			assertThat( em.unwrap( StatelessSessionImplementor.class ).getLoadQueryInfluencers().getTemporalIdentifier() ).isNull();
		}

		try (var em = sf.createEntityAgent(new SessionCreationOption.EffectiveChangeset( 123))) {
			assertThat( em.unwrap( StatelessSessionImplementor.class ).getLoadQueryInfluencers().getTemporalIdentifier() ).isNotNull();
		}
	}

	@Test
	@DomainModel(annotatedClasses = EntityHandlerOptionTests.TestEntity2.class)
	@SessionFactory
	void testTenantIdSession(SessionFactoryScope factoryScope) {
		var sf = factoryScope.getSessionFactory();

		try (var em = sf.createEntityManager()) {
			fail("Expecting an exception here");
		}
		catch (HibernateException e) {
			assertThat(e).hasMessageContaining( "multi-tenancy" );
		}

		try (var em = sf.createEntityManager( new SessionCreationOption.TenantId( "steve" ))) {
			assertThat(em.getTenantIdentifierValue()).isEqualTo( "steve" );
		}
	}

	@Test
	@DomainModel(annotatedClasses = EntityHandlerOptionTests.TestEntity2.class)
	@SessionFactory
	void testTenantIdStateless(SessionFactoryScope factoryScope) {
		var sf = factoryScope.getSessionFactory();

		try (var em = sf.createEntityAgent()) {
			fail("Expecting an exception here");
		}
		catch (HibernateException e) {
			assertThat(e).hasMessageContaining( "multi-tenancy" );
		}

		try (var em = sf.createEntityAgent( new SessionCreationOption.TenantId( "steve" ))) {
			assertThat(em.getTenantIdentifierValue()).isEqualTo( "steve" );
		}
	}

	@Test
	@DomainModel(annotatedClasses = EntityHandlerOptionTests.TestEntity.class)
	@SessionFactory
	void testObserverStateful(SessionFactoryScope factoryScope) {
		var sf = factoryScope.getSessionFactory();
		var observer = new CollectingStatementObserver();

		try (var em = sf.createEntityManager( observer )) {
			em.inTransaction( (t) -> {
				assertThat( observer.getSqlQueries() ).hasSize( 0 );
				em.persist( new TestEntity( 1, "Stuff" ) );
			} );
			assertThat( observer.getSqlQueries() ).hasSize( 1 );
		}
		finally {
			factoryScope.dropData();
		}
	}

	@Test
	@DomainModel(annotatedClasses = EntityHandlerOptionTests.TestEntity.class)
	@SessionFactory
	void testObserverStateless(SessionFactoryScope factoryScope) {
		var sf = factoryScope.getSessionFactory();
		var observer = new CollectingStatementObserver();

		try (var em = sf.createEntityAgent( observer )) {
			em.inTransaction( (t) -> {
				assertThat( observer.getSqlQueries() ).hasSize( 0 );
				em.insert( new TestEntity( 1, "Stuff" ) );
			} );
			assertThat( observer.getSqlQueries() ).hasSize( 1 );
		}
		finally {
			factoryScope.dropData();
		}
	}

	@Test
	@DomainModel(annotatedClasses = EntityHandlerOptionTests.TestEntity.class)
	@SessionFactory
	void testInterceptorStateful(SessionFactoryScope factoryScope) {
		var sf = factoryScope.getSessionFactory();
		var interceptor = new InterceptorImpl();

		try (var em = sf.createEntityManager( interceptor )) {
			em.inTransaction( (t) -> {
				assertThat( interceptor.getCounter() ).isEqualTo( 0 );
				em.persist( new TestEntity( 1, "Stuff" ) );
			} );
			assertThat( interceptor.getCounter() ).isEqualTo( 1 );
		}
		finally {
			factoryScope.dropData();
		}
	}

	@Test
	@DomainModel(annotatedClasses = EntityHandlerOptionTests.TestEntity.class)
	@SessionFactory
	void testInterceptorStateless(SessionFactoryScope factoryScope) {
		var sf = factoryScope.getSessionFactory();
		var interceptor = new InterceptorImpl();

		try (var em = sf.createEntityAgent( interceptor )) {
			em.inTransaction( (t) -> {
				assertThat( interceptor.getCounter() ).isEqualTo( 0 );
				em.insert( new TestEntity( 1, "Stuff" ) );
			} );
			assertThat( interceptor.getCounter() ).isEqualTo( 1 );
		}
		finally {
			factoryScope.dropData();
		}
	}

	@Entity(name = "TestEntity")
	@Table(name = "test_entity")
	@FilterDef(name = "nameFilter", parameters = @ParamDef(name = "name", type = String.class))
	@Filter(name = "nameFilter", condition = "name = :name")
	public static class TestEntity {
		@Id
		private Integer id;
		private String name;

		public TestEntity() {
		}

		public TestEntity(Integer id, String name) {
			this.id = id;
			this.name = name;
		}
	}

	@Entity
	@Table(name = "test_entity2")
	public static class TestEntity2 {
		@Id
		private Integer id;
		private String name;
		@TenantId
		private String segment;
	}

	public static class InterceptorImpl implements Interceptor {
		private int counter;

		public int getCounter() {
			return counter;
		}

		@Override
		public boolean onPersist(
				@Nonnull Object entity,
				@Nullable Object id,
				@Nonnull Object[] state,
				@Nonnull String[] propertyNames,
				@Nonnull Type[] types) {
			counter++;
			return false;
		}

		@Override
		public void onInsert(
				@Nonnull Object entity,
				@Nullable Object id,
				@Nonnull Object[] state,
				@Nonnull String[] propertyNames,
				@Nonnull Type[] propertyTypes) {
			counter++;
		}
	}
}
