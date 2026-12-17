package org.hibernate.loader.ast.internal;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;

import org.hibernate.LockOptions;
import org.hibernate.TransientObjectException;
import org.hibernate.engine.spi.LoadQueryInfluencers;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.loader.ast.spi.Loader;
import org.hibernate.metamodel.mapping.ModelPart;
import org.hibernate.metamodel.mapping.PluralAttributeMapping;
import org.hibernate.sql.ast.spi.creation.SqlAliasBaseManager;
import org.hibernate.sql.ast.spi.query.select.SelectStatement;
import org.hibernate.sql.exec.internal.BaseExecutionContext;
import org.hibernate.sql.exec.internal.JdbcParameterBindingsImpl;
import org.hibernate.sql.exec.spi.JdbcParametersList;
import org.hibernate.sql.exec.spi.JdbcSelect;
import org.hibernate.sql.results.internal.RowTransformerStandardImpl;
import org.hibernate.sql.results.spi.ListResultsConsumer;

import static org.hibernate.internal.util.NullnessUtil.castNonNull;

/**
 * @author Andrea Boriero
 */
public class CollectionElementLoaderByIndex implements Loader {
	private final PluralAttributeMapping attributeMapping;
	private final CollectionPartRestriction indexRestriction;
	private final SelectStatement sqlAst;
	private final JdbcSelect jdbcSelect;
	private final JdbcParametersList jdbcParameters;

	public CollectionElementLoaderByIndex(
			@Nonnull PluralAttributeMapping attributeMapping,
			@Nonnull LoadQueryInfluencers influencers,
			@Nonnull SessionFactoryImplementor sessionFactory) {
		this.attributeMapping = attributeMapping;

		final var keyDescriptor = attributeMapping.getKeyDescriptor();
		final var indexDescriptor = attributeMapping.getIndexDescriptor();

		final List<ModelPart> restrictedParts = new ArrayList<>();
		restrictedParts.add( keyDescriptor );

		indexRestriction = CollectionPartRestriction.of( attributeMapping, castNonNull( indexDescriptor ) );
		indexRestriction.addRestrictedPart( restrictedParts );
		final int keyJdbcCount = keyDescriptor.getJdbcTypeCount() + indexRestriction.getJdbcTypeCount();

		final List<ModelPart> partsToSelect = List.of( attributeMapping.getElementDescriptor() );

		final var jdbcParametersBuilder = JdbcParametersList.newBuilder( keyJdbcCount );
		sqlAst = LoaderSelectBuilder.createSelect(
				attributeMapping,
				partsToSelect,
				restrictedParts,
				null,
				1,
				influencers,
				new LockOptions(),
				jdbcParametersBuilder::add,
				new SqlAliasBaseManager(),
				sessionFactory
		);
		indexRestriction.restrictJoined( sqlAst.getQueryPart().getFirstQuerySpec(), jdbcParametersBuilder::add );
		jdbcParameters = jdbcParametersBuilder.build();
		jdbcSelect = CollectionLookupLoader.translate( sqlAst, sessionFactory );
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

	@Nullable
	public Object load(@Nonnull Object key, @Nonnull Object index, @Nonnull SharedSessionContractImplementor session) {
		final var jdbcParameterBindings = new JdbcParameterBindingsImpl( jdbcParameters.size() );
		int offset = jdbcParameterBindings.registerParametersForEachJdbcValue(
				key,
				attributeMapping.getKeyDescriptor(),
				jdbcParameters,
				session
		);
		try {
			offset += indexRestriction.bind(
					jdbcParameterBindings,
					index,
					offset,
					jdbcParameters,
					session
			);
		}
		catch (TransientObjectException e) {
			// an unsaved entity is not a key of the map
			return null;
		}
		assert offset == jdbcParameters.size();

		final var list = session.getJdbcServices().getJdbcSelectExecutor().list(
				jdbcSelect,
				jdbcParameterBindings,
				new BaseExecutionContext( session ),
				RowTransformerStandardImpl.instance(),
				null,
				ListResultsConsumer.UniqueSemantic.FILTER,
				1
		);
		return list.isEmpty() ? null : list.get( 0 );
	}
}
