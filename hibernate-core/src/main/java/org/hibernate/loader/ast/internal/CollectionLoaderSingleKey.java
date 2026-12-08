package org.hibernate.loader.ast.internal;

import jakarta.annotation.Nonnull;

import org.hibernate.dialect.sql.ast.spi.SqlAstTranslationRequest;

import org.hibernate.LockOptions;
import org.hibernate.collection.spi.PersistentCollection;
import org.hibernate.engine.spi.CollectionKey;
import org.hibernate.engine.spi.EntityHolder;
import org.hibernate.engine.spi.LoadQueryInfluencers;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.engine.spi.SubselectFetch;
import org.hibernate.loader.ast.spi.CollectionLoader;
import org.hibernate.metamodel.mapping.PluralAttributeMapping;
import org.hibernate.query.spi.QueryOptions;
import org.hibernate.sql.ast.spi.creation.SqlAliasBaseManager;
import org.hibernate.sql.ast.spi.query.select.SelectStatement;
import org.hibernate.sql.exec.internal.BaseExecutionContext;
import org.hibernate.sql.exec.internal.JdbcParameterBindingsImpl;
import org.hibernate.sql.exec.spi.JdbcParametersList;
import org.hibernate.sql.exec.spi.JdbcSelect;
import org.hibernate.sql.results.internal.RowTransformerStandardImpl;
import org.hibernate.sql.results.spi.ListResultsConsumer;

import static org.hibernate.sql.exec.spi.JdbcParameterBindings.NO_BINDINGS;

/**
 * Main implementation of CollectionLoader for handling a load of a single collection-key
 *
 * @author Steve Ebersole
 */
public class CollectionLoaderSingleKey implements CollectionLoader {
	private final PluralAttributeMapping attributeMapping;

	private final int keyJdbcCount;

	private final SelectStatement sqlAst;
	private final JdbcSelect jdbcSelect;
	private final JdbcParametersList jdbcParameters;

	public CollectionLoaderSingleKey(
			@Nonnull PluralAttributeMapping attributeMapping,
			@Nonnull LoadQueryInfluencers influencers,
			@Nonnull SessionFactoryImplementor sessionFactory) {
		this.attributeMapping = attributeMapping;

		keyJdbcCount = attributeMapping.getKeyDescriptor().getJdbcTypeCount();
		final var jdbcParametersBuilder = JdbcParametersList.newBuilder();

		final var sqlAliasBaseGenerator = new SqlAliasBaseManager();

		sqlAst = LoaderSelectBuilder.createSelect(
				attributeMapping,
				null,
				attributeMapping.getKeyDescriptor(),
				null,
				1,
				influencers,
				new LockOptions(),
				jdbcParametersBuilder::add,
				sqlAliasBaseGenerator,
				sessionFactory
		);

		jdbcParameters = jdbcParametersBuilder.build();
		jdbcSelect =
				sessionFactory.getJdbcServices().getJdbcEnvironment().getSqlAstTranslatorFactory()
						.buildTranslator( new SqlAstTranslationRequest.Select( sessionFactory, sqlAst ) )
						.translate( NO_BINDINGS, QueryOptions.NONE );
	}

	/**
	 * A collection loader retaining the fetch subtree planned for a query fetch.
	 */
	public CollectionLoaderSingleKey(
			PluralAttributeMapping attributeMapping,
			SelectStatement sqlAst,
			JdbcParametersList jdbcParameters,
			SessionFactoryImplementor sessionFactory
	) {
		this.attributeMapping = attributeMapping;
		this.keyJdbcCount = attributeMapping.getKeyDescriptor().getJdbcTypeCount();
		this.sqlAst = sqlAst;
		this.jdbcParameters = jdbcParameters;
		this.jdbcSelect = sessionFactory.getJdbcServices().getJdbcEnvironment().getSqlAstTranslatorFactory()
				.buildTranslator( new SqlAstTranslationRequest.Select( sessionFactory, sqlAst ) )
				.translate( NO_BINDINGS, QueryOptions.NONE );
	}

	@Nonnull
	@Override
	public PluralAttributeMapping getLoadable() {
		return getAttributeMapping();
	}

	@Nonnull
	public PluralAttributeMapping getAttributeMapping() {
		return attributeMapping;
	}

	@Nonnull
	public SelectStatement getSqlAst() {
		return sqlAst;
	}

	@Nonnull
	public JdbcParametersList getJdbcParameters() {
		return jdbcParameters;
	}

	@Nonnull
	@Override
	public PersistentCollection<?> load(@Nonnull Object key, @Nonnull SharedSessionContractImplementor session) {
		final var collectionKey = session.generateCollectionKey( attributeMapping.getCollectionDescriptor(), key );

		final var jdbcParameterBindings = new JdbcParameterBindingsImpl( keyJdbcCount );
		int offset = jdbcParameterBindings.registerParametersForEachJdbcValue(
				key,
				attributeMapping.getKeyDescriptor(),
				jdbcParameters,
				session
		);
		assert offset == jdbcParameters.size();

		final var subSelectFetchableKeysHandler = SubselectFetch.createRegistrationHandler(
				session.getPersistenceContext().getBatchFetchQueue(),
				sqlAst,
				jdbcParameters,
				jdbcParameterBindings
		);

		session.getFactory().getJdbcServices().getJdbcSelectExecutor().list(
				jdbcSelect,
				jdbcParameterBindings,
				new CollectionLoaderSingleKeyExecutionContext( session, collectionKey, subSelectFetchableKeysHandler ),
				RowTransformerStandardImpl.instance(),
				ListResultsConsumer.UniqueSemantic.FILTER
		);

		return session.getPersistenceContext().getCollection( collectionKey );
	}

	private static class CollectionLoaderSingleKeyExecutionContext extends BaseExecutionContext {
		private final CollectionKey collectionKey;
		private final SubselectFetch.RegistrationHandler subSelectFetchableKeysHandler;

		CollectionLoaderSingleKeyExecutionContext(
				@Nonnull SharedSessionContractImplementor session,
				@Nonnull CollectionKey collectionKey,
				@Nonnull SubselectFetch.RegistrationHandler subSelectFetchableKeysHandler) {
			super( session );
			this.collectionKey = collectionKey;
			this.subSelectFetchableKeysHandler = subSelectFetchableKeysHandler;
		}

		@Nonnull
		@Override
		public CollectionKey getCollectionKey() {
			return collectionKey;
		}

		@Override
		public void registerLoadingEntityHolder(@Nonnull EntityHolder holder) {
			subSelectFetchableKeysHandler.addKey( holder );
		}
	}
}
