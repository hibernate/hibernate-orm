package org.hibernate.query.sql.internal;

import jakarta.annotation.Nonnull;
import jakarta.persistence.AttributeConverter;
import jakarta.persistence.CacheRetrieveMode;
import jakarta.persistence.CacheStoreMode;
import jakarta.persistence.EntityGraph;
import jakarta.persistence.FlushModeType;
import jakarta.persistence.LockModeType;
import jakarta.persistence.Parameter;
import jakarta.persistence.PessimisticLockScope;
import jakarta.persistence.QueryFlushMode;
import jakarta.persistence.Statement;
import jakarta.persistence.TemporalType;
import jakarta.persistence.Timeout;
import jakarta.persistence.Tuple;
import jakarta.persistence.TypedQuery;
import jakarta.persistence.metamodel.SingularAttribute;
import jakarta.persistence.metamodel.Type;
import jakarta.persistence.sql.EntityMapping;
import jakarta.annotation.Nullable;
import org.hibernate.CacheMode;
import org.hibernate.HibernateException;
import org.hibernate.LockMode;
import org.hibernate.Locking;
import org.hibernate.ScrollMode;
import org.hibernate.ScrollableResults;
import org.hibernate.UnknownProfileException;
import org.hibernate.engine.query.spi.NativeQueryInterpreter;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.dialect.pagination.spi.PaginationRequest;
import org.hibernate.graph.GraphSemantic;
import org.hibernate.internal.util.OptionsHelper;
import org.hibernate.jpa.spi.NativeQueryArrayTransformer;
import org.hibernate.jpa.spi.NativeQueryConstructorTransformer;
import org.hibernate.jpa.spi.NativeQueryListTransformer;
import org.hibernate.jpa.spi.NativeQueryMapTransformer;
import org.hibernate.jpa.spi.NativeQueryTupleTransformer;
import org.hibernate.metamodel.mapping.EntityAssociationMapping;
import org.hibernate.metamodel.mapping.EntityMappingType;
import org.hibernate.metamodel.mapping.ModelPart;
import org.hibernate.metamodel.mapping.PluralAttributeMapping;
import org.hibernate.metamodel.mapping.internal.EmbeddedAttributeMapping;
import org.hibernate.metamodel.model.domain.BasicDomainType;
import org.hibernate.query.IllegalMutationQueryException;
import org.hibernate.query.IllegalSelectQueryException;
import org.hibernate.query.KeyedPage;
import org.hibernate.query.KeyedResultList;
import org.hibernate.query.MutationQuery;
import org.hibernate.query.NativeQuery;
import org.hibernate.query.Page;
import org.hibernate.query.PathException;
import org.hibernate.query.QueryParameter;
import org.hibernate.query.ResultListTransformer;
import org.hibernate.query.SelectionQuery;
import org.hibernate.query.TupleTransformer;
import org.hibernate.query.internal.AbstractQuery;
import org.hibernate.query.internal.DelegatingDomainQueryExecutionContext;
import org.hibernate.query.internal.ResultSetMappingResolutionContext;
import org.hibernate.query.named.spi.NamedNativeQueryMemento;
import org.hibernate.query.named.spi.NamedResultSetMappingMemento;
import org.hibernate.query.named.internal.NativeMutationMementoImpl;
import org.hibernate.query.named.internal.NativeSelectionMementoImpl;
import org.hibernate.query.results.internal.Builders;
import org.hibernate.query.results.internal.ResultSetMappingImpl;
import org.hibernate.query.results.internal.dynamic.DynamicResultBuilderBasicStandard;
import org.hibernate.query.results.internal.dynamic.DynamicResultBuilderEntityStandard;
import org.hibernate.query.results.internal.dynamic.DynamicResultBuilderInstantiation;
import org.hibernate.query.results.internal.implicit.ImplicitResultClassBuilder;
import org.hibernate.query.results.spi.ResultBuilder;
import org.hibernate.query.results.spi.ResultSetMapping;
import org.hibernate.query.spi.DomainQueryExecutionContext;
import org.hibernate.query.spi.Limit;
import org.hibernate.query.spi.NonSelectQueryPlan;
import org.hibernate.query.spi.ParameterMetadataImplementor;
import org.hibernate.query.spi.QueryInterpretationCache;
import org.hibernate.query.spi.QueryOptions;
import org.hibernate.query.spi.QueryParameterBinding;
import org.hibernate.query.spi.QueryParameterBindings;
import org.hibernate.query.spi.SelectQueryPlan;
import org.hibernate.query.spi.SelectionQueryImplementor;
import org.hibernate.query.sql.spi.NativeQueryImplementor;
import org.hibernate.query.sql.spi.NativeSelectQueryDefinition;
import org.hibernate.query.sql.spi.NativeSelectQueryPlan;
import org.hibernate.query.sql.spi.NonSelectInterpretationsKey;
import org.hibernate.query.sql.spi.ParameterInterpretation;
import org.hibernate.query.sql.spi.ParameterOccurrence;
import org.hibernate.query.sql.spi.SelectInterpretationsKey;
import org.hibernate.sql.exec.internal.CallbackImpl;
import org.hibernate.sql.exec.spi.Callback;
import org.hibernate.sql.results.graph.Fetchable;
import org.hibernate.sql.results.spi.SingleResultConsumer;
import org.hibernate.type.BasicType;
import org.hibernate.type.BasicTypeReference;
import org.hibernate.type.BasicTypeRegistry;
import org.hibernate.type.descriptor.java.JavaType;
import org.hibernate.type.descriptor.java.spi.UnknownBasicJavaType;
import org.hibernate.type.spi.TypeConfiguration;

import java.io.Serializable;
import java.time.Instant;
import java.util.Calendar;
import java.util.Collection;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static java.util.Collections.addAll;
import static org.hibernate.internal.util.PrimitiveHelper.boxedType;
import static org.hibernate.internal.util.ReflectHelper.isClass;
import static org.hibernate.internal.util.StringHelper.unqualify;
import static org.hibernate.internal.util.collections.CollectionHelper.makeCopy;
import static org.hibernate.internal.util.type.PrimitiveWrappers.canonicalize;
import static org.hibernate.jpa.HibernateHints.HINT_NATIVE_LOCK_MODE;
import static org.hibernate.query.results.internal.jpa.JpaMappingHelper.toHibernateMapping;
import static org.hibernate.query.results.spi.ResultSetMapping.resolveResultSetMapping;
import static org.hibernate.query.sqm.internal.SqmUtil.isResultTypeAlwaysAllowed;
import static org.hibernate.sql.ast.internal.ParameterMarkerStrategyStandard.isStandardRenderer;

/**
 * @author Steve Ebersole
 */
public class NativeQueryImpl<R>
		extends AbstractQuery<R>
		implements NativeQueryImplementor<R>, DomainQueryExecutionContext, ResultSetMappingResolutionContext {

	private final String sqlString;
	private final String originalSqlString;
	private final ParameterMetadataImplementor parameterMetadata;
	private final List<ParameterOccurrence> parameterOccurrences;
	private final QueryParameterBindings parameterBindings;

	/// The requested result type, exposed by the query API and used for compatibility checks.
	private final Class<R> resultType;
	/// The type used to construct implicit results, which may be more specific than the requested result type.
	private final Class<?> resultMappingType;
	private final ResultSetMapping resultSetMapping;
	private final boolean resultMappingSuppliedToCtor;
	private final HashMap<String, EntityMappingType> entityMappingTypeByTableAlias = new HashMap<>();

	private @Nullable TupleTransformer<?> automaticTupleTransformer;

	private Boolean startsWithSelect;
	private Set<String> querySpaces;
	private Callback callback;

	/**
	 * The simplest, though trickiest, constructor form.
	 * We will ultimately need to make a determination (guess), if possible,
	 * whether the query is a selection or mutation.
	 *
	 * @see org.hibernate.SharedSessionContract#createNativeQuery(String)
	 * @see #isSelectQuery
	 */
	public NativeQueryImpl(String incomingSqlString, SharedSessionContractImplementor session) {
		super( session );
		final var factory = session.getFactory();

		originalSqlString = incomingSqlString;
		querySpaces = new HashSet<>();

		final var parameterInterpretation = resolveParameterInterpretation( incomingSqlString, session );
		sqlString = parameterInterpretation.getAdjustedSqlString();
		parameterMetadata = parameterInterpretation.toParameterMetadata( session );
		parameterOccurrences = parameterInterpretation.getOrderedParameterOccurrences();
		parameterBindings = parameterMetadata.createBindings( factory );

		// We don't know (yet).  Create an "implicit" ResultSetMapping...
		resultType = null;
		resultMappingType = null;
		var resultSetMappingProducer = factory.getJdbcValuesMappingProducerProvider();
		resultSetMapping = resultSetMappingProducer.buildResultSetMapping( sqlString, true, factory );
		resultMappingSuppliedToCtor = false;
	}

	/**
	 * Dynamic mutation native query.  Here, we know the query is a mutation up front.
	 *
	 * @param flag The parameter value is not used.  It is just used to differentiate
	 * between other constructors.
	 *
	 * @see org.hibernate.SharedSessionContract#createNativeStatement(String)
	 */
	public NativeQueryImpl(String sql, boolean flag, SharedSessionContractImplementor session) {
		super( session );

		originalSqlString = sql;
		startsWithSelect = false;
		querySpaces = new HashSet<>();

		final var parameterInterpretation = resolveParameterInterpretation( sql, session );
		sqlString = parameterInterpretation.getAdjustedSqlString();
		parameterMetadata = parameterInterpretation.toParameterMetadata( session );
		parameterOccurrences = parameterInterpretation.getOrderedParameterOccurrences();
		parameterBindings = parameterMetadata.createBindings( session.getFactory() );

		resultType = null;
		resultMappingType = null;
		resultSetMapping = MutationResultSetMapping.INSTANCE;
		resultMappingSuppliedToCtor = false;
	}

	/**
	 * Used from selection native query memento.  We know this is a selection.
	 *
	 * @param selectionMemento The named query or stored reference memento.
	 * @param specifiedResultType The type specified on the API call at
	 * 		{@linkplain org.hibernate.SharedSessionContract#createNamedQuery(String, Class)}
	 * 		or {@linkplain org.hibernate.SharedSessionContract#createNamedQuery(String, String, Class)}.
	 * 		May be {@code null}.
	 * @param specifiedResultSetMappingName The result-set mapping name specified on the API call at
	 * 		{@linkplain org.hibernate.SharedSessionContract#createNamedQuery(String, String)}
	 * 		or {@linkplain org.hibernate.SharedSessionContract#createNamedQuery(String, String, Class)}.
	 * 		May be {@code null}.
	 *
	 * @apiNote We expect one of or both of {@code specifiedResultType} and
	 * {@code specifiedResultSetMappingName} to be non-null.
	 *
	 * @see org.hibernate.SharedSessionContract#createNamedQuery(String)
	 * @see org.hibernate.SharedSessionContract#createNamedQuery(String, Class)
	 * @see org.hibernate.SharedSessionContract#createNamedQuery(String, String)
	 * @see org.hibernate.SharedSessionContract#createNamedQuery(String, String, Class)
	 *
	 * @see #NativeQueryImpl(NativeSelectionMementoImpl, Supplier, ResultSetMappingPopulator, Class, SharedSessionContractImplementor)
	 */
	public NativeQueryImpl(
			NativeSelectionMementoImpl<?> selectionMemento,
			@Nullable Class<R> specifiedResultType,
			@Nullable String specifiedResultSetMappingName,
			SharedSessionContractImplementor session) {
		this(
				selectionMemento,
				() -> {
					final String name =
							resultSetMappingName( selectionMemento, specifiedResultType,
									specifiedResultSetMappingName );
					final boolean dynamicMapping = selectionMemento.getResultType() != null
							&& specifiedResultSetMappingName == null
							&& selectionMemento.getResultMappingName() == null;
					return resolveResultSetMapping( name, dynamicMapping, session.getFactory() );
				},
				(resultSetMapping, querySpaceConsumer, context) ->
						populateMapping(
								selectionMemento,
								specifiedResultSetMappingName,
								session,
								resultSetMapping,
								querySpaceConsumer,
								context
						),
				specifiedResultType,
				session
		);
	}

	private static <R> String resultSetMappingName(
			NativeSelectionMementoImpl<?> selectionMemento,
			@Nullable Class<R> specifiedResultType,
			@Nullable String specifiedResultSetMappingName) {
		if ( specifiedResultType == null && specifiedResultSetMappingName == null ) {
			// We have neither - SharedSessionContract#createNamedQuery(String) form was called.
			// Use what's on the selection memento
			return resultSetMappingName( selectionMemento );
		}
		else if ( specifiedResultSetMappingName != null ) {
			// One of the forms passing an explicit result-set mapping name was used -
			//		- SharedSessionContract#createNamedQuery(String, String)
			//		- SharedSessionContract#createNamedQuery(String, String, Class)
			// Use specified explicit name
			return specifiedResultSetMappingName;
		}
		else {
			return specifiedResultType.getName();
		}
	}

	private static boolean populateMapping(
			NativeSelectionMementoImpl<?> selectionMemento,
			@Nullable String specifiedResultSetMappingName,
			SharedSessionContractImplementor session,
			ResultSetMapping resultSetMapping,
			Consumer<String> querySpaceConsumer,
			ResultSetMappingResolutionContext context) {
		if ( specifiedResultSetMappingName != null ) {
			populateResultSetMappingFromSpecifiedName(
					specifiedResultSetMappingName,
					resultSetMapping,
					querySpaceConsumer,
					context,
					session
			);
			return true;
		}
		else {
			return populateResultSetMappingFromQueryMemento(
					selectionMemento,
					resultSetMapping,
					querySpaceConsumer,
					context,
					session
			);
		}
	}

	@FunctionalInterface
	private interface ResultSetMappingPopulator {
		boolean resolveResultSetMapping(
				ResultSetMapping resultSetMapping,
				Consumer<String> querySpaceConsumer,
				ResultSetMappingResolutionContext context);
	}

	private NativeQueryImpl(
			NativeSelectionMementoImpl<?> selectionMemento,
			Supplier<ResultSetMapping> resultSetMappingCreator,
			ResultSetMappingPopulator resultSetMappingHandler,
			@Nullable Class<R> resultClass,
			SharedSessionContractImplementor session) {
		super( session );
		originalSqlString = selectionMemento.getOriginalSqlString();
		querySpaces = new HashSet<>();

		final var parameterInterpretation = resolveParameterInterpretation( originalSqlString, session );
		sqlString = parameterInterpretation.getAdjustedSqlString();
		parameterMetadata = parameterInterpretation.toParameterMetadata( session );
		parameterOccurrences = parameterInterpretation.getOrderedParameterOccurrences();
		parameterBindings = parameterMetadata.createBindings( session.getFactory() );

		resultSetMapping = resultSetMappingCreator.get();
		resultMappingSuppliedToCtor =
				resultSetMappingHandler.resolveResultSetMapping( resultSetMapping, querySpaces::add, this );

		// There are three types to distinguish here:
		// - resultClass (stored as resultType) is the type requested by the caller;
		// - selectionMemento.getResultType() is the type declared by the named query;
		// - resultMappingType is the type used to construct implicit results.
		// If builders already describe the results, they determine their construction.
		// Otherwise, prefer the declared type, so requesting Object for a declared record
		// still constructs that record. Use the requested type only when no type was declared.
		resultType = resultClass;
		resultMappingType = !resultMappingSuppliedToCtor && selectionMemento.getResultType() != null
				? selectionMemento.getResultType()
				: resultClass;
		if ( resultMappingSuppliedToCtor ) {
			handleExplicitResultSetMapping();
		}
		else {
			checkResultType( resultClass, selectionMemento.getResultType() );
			handleImplicitResultSetMapping( session );
		}

		checkResultType( resultClass, resultSetMapping );
		applyMementoOptions( selectionMemento );
	}

	private static NamedResultSetMappingMemento resultSetMappingMemento(
			String resultSetMappingName, SharedSessionContractImplementor session) {
		return session.getFactory().getQueryEngine().getNamedObjectRepository()
				.getResultSetMappingMemento( resultSetMappingName );
	}

	private static void populateResultSetMappingFromSpecifiedName(
			String resultSetMappingName,
			ResultSetMapping resultSetMapping,
			Consumer<String> querySpaceConsumer,
			ResultSetMappingResolutionContext context,
			SharedSessionContractImplementor session) {
		final var mappingMemento = resultSetMappingMemento( resultSetMappingName, session );
		assert mappingMemento != null;
		mappingMemento.resolve( resultSetMapping, querySpaceConsumer, context );
	}

	/// Returns true when result builders describe the mapping, including builders inferred
	/// from a declared entity or scalar type. False leaves implicit tuple handling to the caller.
	private static boolean populateResultSetMappingFromQueryMemento(
			NativeSelectionMementoImpl<?> selectionMemento,
			ResultSetMapping resultSetMapping,
			Consumer<String> querySpaceConsumer,
			ResultSetMappingResolutionContext context,
			SharedSessionContractImplementor session) {
		if ( selectionMemento.getResultMappingName() != null ) {
			final var resultSetMappingMemento =
					resultSetMappingMemento( selectionMemento.getResultMappingName(), session );
			if ( resultSetMappingMemento != null ) {
				resultSetMappingMemento.resolve( resultSetMapping, querySpaceConsumer, context );
				return true;
			}
		}
		else if ( selectionMemento.getResultType() != null ) {
			final var resultClass = selectionMemento.getResultType();
			// The factory returns an entity builder for entities, but uses ImplicitResultClassBuilder
			// for every other class. That builder can map a basic scalar; it cannot construct a DTO
			// from several columns or package a tuple as Object[], Tuple, List, or Map.
			final var resultBuilder = Builders.resultClassBuilder( resultClass, context );
			if ( resultBuilder instanceof ImplicitResultClassBuilder
					&& ( isResultTypeAlwaysAllowed( resultClass )
							|| isConstructorResultType( resultClass, context.getTypeConfiguration() ) ) ) {
				// Leave the columns implicit and let the declared type select the tuple transformer.
				return false;
			}
			// Retain entity and scalar builders: they preserve the declared mapping and scalar
			// conversion even when the caller requests a supertype such as Object or Number.
			resultSetMapping.addResultBuilder( resultBuilder );
			return true;
		}

		return false;
	}

	private static String resultSetMappingName(NativeSelectionMementoImpl<?> memento) {
		if ( memento.getResultMappingName() != null ) {
			return memento.getResultMappingName();
		}
		else if ( memento.getResultType() != null ) {
			return memento.getResultType().getName();
		}
		else {
			return memento.getSqlString();
		}
	}

	/**
	 * Used to construct a native mutation query from a memento.
	 *
	 * @see org.hibernate.SharedSessionContract#createNamedStatement(String)
	 */
	public NativeQueryImpl(
			NativeMutationMementoImpl<?> mutationMemento,
			SharedSessionContractImplementor session) {
		super( session );

		originalSqlString = mutationMemento.getOriginalSqlString();
		startsWithSelect = false;
		querySpaces = new HashSet<>();

		final var parameterInterpretation = resolveParameterInterpretation( originalSqlString, session );
		sqlString = parameterInterpretation.getAdjustedSqlString();
		parameterMetadata = parameterInterpretation.toParameterMetadata( session );
		parameterOccurrences = parameterInterpretation.getOrderedParameterOccurrences();
		parameterBindings = parameterMetadata.createBindings( session.getFactory() );

		resultType = null;
		resultMappingType = null;
		resultSetMapping = MutationResultSetMapping.INSTANCE;
		resultMappingSuppliedToCtor = false;
		super.applyMementoOptions( mutationMemento );

		final var mementoQuerySpaces = mutationMemento.getQuerySpaces();
		if ( mementoQuerySpaces != null ) {
			querySpaces = makeCopy( mementoQuerySpaces );
		}
	}

	/**
	 * @see jakarta.persistence.EntityHandler#createNativeQuery(String, jakarta.persistence.sql.ResultSetMapping)
	 */
	public NativeQueryImpl(
			String sql,
			jakarta.persistence.sql.ResultSetMapping<R> resultSetMapping,
			SharedSessionContractImplementor session) {
		super( session );
		final var factory = session.getFactory();
		originalSqlString = sql;
		startsWithSelect = true;
		querySpaces = new HashSet<>();

		final var parameterInterpretation = resolveParameterInterpretation( sql, session );
		sqlString = parameterInterpretation.getAdjustedSqlString();
		parameterMetadata = parameterInterpretation.toParameterMetadata( session );
		parameterOccurrences = parameterInterpretation.getOrderedParameterOccurrences();
		parameterBindings = parameterMetadata.createBindings( factory );

		this.resultSetMapping = toHibernateMapping( resultSetMapping, factory );
		resultMappingSuppliedToCtor = true;
		resultType = resultSetMapping.type();
		resultMappingType = resultType;
	}

	private NativeQueryImpl(
			NativeQueryImpl<?> original,
			jakarta.persistence.sql.ResultSetMapping<R> resultSetMapping) {
		super( original.session, original.queryOptions );
		automaticTupleTransformer = original.automaticTupleTransformer;
		final var factory = session.getFactory();
		originalSqlString = original.originalSqlString;
		sqlString = original.sqlString;
		startsWithSelect = true;
		querySpaces = makeCopy( original.querySpaces );

		parameterMetadata = original.parameterMetadata;
		parameterOccurrences = original.parameterOccurrences;
		parameterBindings = parameterMetadata.createBindings( factory );
		original.getQueryParameterBindings().visitBindings( this::setBindValues );

		this.resultSetMapping = toHibernateMapping( resultSetMapping, factory );
		resultMappingSuppliedToCtor = true;
		resultType = resultSetMapping.type();
		resultMappingType = resultType;
	}

	public NativeQueryImpl(
			String sql,
			NamedResultSetMappingMemento resultSetMappingMemento,
			Class<R> resultClass,
			SharedSessionContractImplementor session) {
		super( session );
		final var factory = session.getFactory();
		originalSqlString = sql;
		startsWithSelect = true;
		querySpaces = new HashSet<>();

		final var parameterInterpretation = resolveParameterInterpretation( sql, session );
		sqlString = parameterInterpretation.getAdjustedSqlString();
		parameterMetadata = parameterInterpretation.toParameterMetadata( session );
		parameterOccurrences = parameterInterpretation.getOrderedParameterOccurrences();
		parameterBindings = parameterMetadata.createBindings( factory );

		resultType = resultClass;
		resultMappingType = resultClass;
		if ( resultSetMappingMemento != null ) {
			resultSetMapping = factory.getJdbcValuesMappingProducerProvider()
					.buildResultSetMapping( null, true, factory );
			resultSetMappingMemento.resolve( resultSetMapping, this::addSynchronizedQuerySpace, this );
			resultMappingSuppliedToCtor = true;
			handleExplicitResultSetMapping();
		}
		else {
			resultSetMapping = resolveResultSetMapping( sql, true, factory );
			resultMappingSuppliedToCtor = false;
			handleImplicitResultSetMapping( session );
		}
	}

	@Override
	@Nullable
	public Boolean isSelectQuery() {
		if ( resultMappingSuppliedToCtor
			|| resultSetMapping.getNumberOfResultBuilders() > 0
			|| isReadOnly()
			// as a last resort, see if the SQL starts with "select"
			|| startsWithSelect() ) {
			return true;
		}
		else {
			return null;
		}
	}

	@Override
	@Nonnull
	public NamedNativeQueryMemento<R> toMemento(@Nonnull String name) {
		if ( isSelectQuery() == Boolean.TRUE ) {
			return toSelectionMemento( name );
		}
		else if ( isSelectQuery() == Boolean.FALSE ) {
			return toMutationMemento( name );
		}
		else {
			throw new IllegalStateException( "Unsure how to create named query memento for native query - " + this );
		}
	}

	@Override
	@Nonnull
	public NativeMutationMementoImpl<R> toMutationMemento(@Nonnull String name) {
		errorIfSelectForSure();
		final var options = getQueryOptions();
		return new NativeMutationMementoImpl<>(
				name,
				originalSqlString,
				null,
				options.getQueryFlushMode(),
				options.getTimeout(),
				getComment(),
				getHints(),
				querySpaces
		);
	}

	@Override
	@SuppressWarnings({"removal", "unchecked"})
	@Nonnull
	public NativeSelectionMementoImpl<R> toSelectionMemento(@Nonnull String name) {
		errorIfNotSelectForSure();
		final var options = getQueryOptions();
		return new NativeSelectionMementoImpl<>(
				name,
				originalSqlString,
				(Class<R>) resultMappingType,
				// todo (jpa4) : we need a "resolvable reference" to result-set-mappings
				//		think about the case of an applied j.p.sql.ResultSetMapping
				null,
				querySpaces,
				options.getQueryFlushMode(),
				options.getTimeout(),
				options.getComment(),
				options.isReadOnly(),
				options.getFetchSize(),
				options.getFirstRow(),
				options.getMaxRows(),
				options.isResultCachingEnabled(),
				options.getCacheMode(),
				options.getResultCacheRegionName(),
				options.getLockOptions().getLockMode(),
				options.getLockOptions().getLockScope(),
				options.getLockOptions().getTimeout(),
				options.getLockOptions().getFollowOnStrategy(),
				getHints()
		);
	}

//	private Class<R> extractResultClass(ResultSetMapping resultSetMapping) {
//		final List<ResultBuilder> resultBuilders = resultSetMapping.getResultBuilders();
//		if ( resultBuilders.size() == 1 ) {
//			final ResultBuilder resultBuilder = resultBuilders.get( 0 );
//			if ( resultBuilder instanceof ImplicitResultClassBuilder
//				|| resultBuilder instanceof ImplicitModelPartResultBuilderEntity
//				|| resultBuilder instanceof DynamicResultBuilderEntityCalculated ) {
//				//noinspection unchecked
//				return (Class<R>) resultBuilder.getJavaType();
//			}
//		}
//		return null;
//	}

	@Override
	@Nonnull
	public <X> SelectionQueryImplementor<X> asSelectionQuery(@Nonnull EntityGraph<X> graph, @Nonnull GraphSemantic semantic) {
		throw new IllegalSelectQueryException( "Not a HQL query", getQueryString() );
	}

	@Override
	@Nonnull
	public NativeQueryImplementor<R> asSelectionQuery() {
		errorIfNotSelectForSure();
		return this;
	}

	@Override
	@Nonnull
	public <X> NativeQueryImplementor<X> asSelectionQuery(@Nonnull Class<X> type) {
		errorIfNotSelectForSure();
		final var mapping = resultSetMapping();
		final var tupleTransformer = queryOptions.getTupleTransformer();
		// A type cast does not add an entity mapping to implicit JDBC results.
		if ( mapping.getNumberOfResultBuilders() == 0
				&& getMappingMetamodel().isEntityClass( type )
				&& ( tupleTransformer == null || tupleTransformer == automaticTupleTransformer )
				&& queryOptions.getResultListTransformer() == null ) {
			throw new IllegalArgumentException( "Native query has no result set mapping for entity '"
					+ type.getName() + "'" );
		}
		checkResultType( type, mapping );
		//noinspection unchecked
		return (NativeQueryImplementor<X>) this;
	}

	@Override
	@Nonnull
	public <X> NativeQueryImplementor<X> asSelectionQuery(@Nonnull EntityGraph<X> entityGraph) {
		throw new HibernateException( "A native SQL query cannot use EntityGraphs" );
	}

	@Override
	@Nonnull
	public NativeQueryImplementor<R> asMutationQuery() {
		errorIfSelectForSure();
		return this;
	}

	private ParameterInterpretation resolveParameterInterpretation(
			String sqlString, SharedSessionContractImplementor session) {
		return getInterpretationCache( session )
				.resolveNativeQueryParameters( sqlString,
						s -> parameterInterpretation( sqlString ) );
	}

	private ParameterInterpretationImpl parameterInterpretation(String sqlString) {
		return ParameterInterpretationImpl.interpretParameters( sqlString, getSessionFactory() );
	}

	protected void applyMementoOptions(NamedNativeQueryMemento<?> memento) {
		super.applyMementoOptions( memento );

		if ( memento.getMaxResults() != null ) {
			queryOptions.getLimit().setMaxRows( memento.getMaxResults() );
		}
		if ( memento.getFirstResult() != null ) {
			queryOptions.getLimit().setFirstRow( memento.getFirstResult() );
		}

		final var mementoQuerySpaces = memento.getQuerySpaces();
		if ( mementoQuerySpaces != null ) {
			querySpaces = makeCopy( mementoQuerySpaces );
		}
	}

	private IllegalArgumentException buildIncompatibleException(Class<?> resultClass, Class<?> actualResultClass) {
		final String resultClassName = resultClass.getName();
		final String actualResultClassName = actualResultClass.getName();
		if ( resultClassName.equals( actualResultClassName ) ) {
			return new IllegalArgumentException(
					"Type specified for TypedQuery [" + resultClassName +
							"] is incompatible with the query return type of the same name." +
							" Both classes have the same name but are different as they have been loaded respectively by Classloaders " +
							resultClass.getClassLoader().toString() + ", " + actualResultClass.getClassLoader().toString() +
							". This suggests a classloader bug in the Runtime executing Hibernate ORM, or in the integration code."
			);
		}
		else {
			return new IllegalArgumentException(
					"Type specified for TypedQuery [" + resultClassName +
							"] is incompatible with query return type [" + actualResultClass + "]"
			);
		}
	}

	@Override
	@Nullable
	public String getQueryString() {
		return sqlString;
	}

	@Override
	@Nonnull
	public ParameterMetadataImplementor getParameterMetadata() {
		return parameterMetadata;
	}

	@Override
	public Callback getCallback() {
		if ( callback == null ) {
			callback = new CallbackImpl();
		}
		return callback;
	}

	@Override
	public boolean hasCallbackActions() {
		return callback != null && callback.hasAfterLoadActions();
	}

	/*
	 * Used by Hibernate Reactive
	 */
	protected void resetCallback() {
		callback = null;
	}

	@Override
	@Nonnull
	public QueryParameterBindings getQueryParameterBindings() {
		return parameterBindings;
	}

	@Override
	@Nonnull
	public QueryParameterBindings getParameterBindings() {
		return getQueryParameterBindings();
	}

	@Override
	@Nullable
	public Class<R> getResultType() {
		errorIfNotSelectForSure();
		return resultType;
	}

	private boolean isNotSelectForSure() {
		return isSelectQuery() == Boolean.FALSE;
	}

	private void errorIfNotSelectForSure() {
		if ( isNotSelectForSure() ) {
			// we unequivocally know it IS NOT a select query
			throw new IllegalSelectQueryException( "Not a select query", sqlString );
		}
	}

	private void errorIfSelectForSure() {
		if ( isSelectQuery() == Boolean.TRUE ) {
			// we unequivocally know it IS a select query
			throw new IllegalMutationQueryException( "Not a mutation query", sqlString );
		}
	}

	@Override
	@Nullable
	public Class<R> getTargetType() {
		return resultType;
	}

	@Override
	@Nonnull
	public NativeQueryImplementor<R> setTimeout(@Nullable Timeout timeout) {
		super.setTimeout( timeout );
		return this;
	}

	@Override
	@Nullable
	public LockModeType getLockMode() {
		// JPA says this is illegal
		throw new IllegalStateException( "LockModeType not supported for native query" );
	}

	@Override
	@Nonnull
	public NativeQueryImplementor<R> setLockMode(@Nonnull LockModeType lockModeType) {
		// JPA says this is illegal
		throw new IllegalStateException( "LockModeType not supported for native query" );
	}

	@Override
	@Nonnull
	public NativeQueryImplementor<R> setHibernateLockMode(@Nonnull LockMode lockMode) {
		//noinspection removal
		queryOptions.getLockOptions().setLockMode( lockMode );
		return this;
	}

	@Override
	@Nullable
	public Timeout getLockTimeout() {
		return null;
	}

	@Override
	@Nonnull
	public NativeQueryImplementor<R> setLockTimeout(@Nullable Timeout lockTimeout) {
		throw new IllegalStateException( "Lock timeout not supported for native query" );
	}

	@Override
	@Nonnull
	public NativeQueryImplementor<R> setLockScope(@Nonnull PessimisticLockScope lockScope) {
		//noinspection removal
		queryOptions.getLockOptions().setLockScope( lockScope );
		return this;
	}

	@Override @Deprecated
	@SuppressWarnings("removal")
	@Nonnull
	public NativeQueryImplementor<R> disableFetchProfile(@Nonnull String profileName) {
		queryOptions.disableFetchProfile( profileName );
		return this;
	}

	@Override @Deprecated
	@SuppressWarnings("removal")
	@Nonnull
	public NativeQueryImplementor<R> enableFetchProfile(@Nonnull String profileName) {
		if ( getSessionFactory().containsFetchProfileDefinition( profileName ) ) {
			getQueryOptions().enableFetchProfile( profileName );
			return this;
		}
		else {
			throw new UnknownProfileException( profileName );
		}
	}

	@Override
	@Nonnull
	public NativeQueryImplementor<R> setPage(@Nonnull Page page) {
		final var limit = queryOptions.getLimit();
		limit.setFirstRow( page.getFirstResult() );
		limit.setMaxRows( page.getMaxResults() );
		return this;
	}

	@Override
	@Nonnull
	public NativeQueryImplementor<R> setFollowOnStrategy(@Nonnull Locking.FollowOn followOnStrategy) {
		//noinspection removal
		queryOptions.getLockOptions().setFollowOnStrategy( followOnStrategy );
		return this;
	}

	@Override
	@Nullable
	public Integer getFetchSize() {
		return queryOptions.getFetchSize();
	}

	@Override
	@Nullable
	public String getCacheRegion() {
		return queryOptions.getResultCacheRegionName();
	}

	@Override
	@Nonnull
	public MutationQuery asStatement() {
		try {
			return asMutationQuery();
		}
		catch (IllegalMutationQueryException e) {
			throw new IllegalStateException( "Cannot convert a native query to a statement", e );
		}
	}

	@Override
	@Nonnull
	public <T> SelectionQuery<T> ofType(@Nonnull Class<T> resultType) {
		try {
			return asSelectionQuery( resultType );
		}
		catch (IllegalSelectQueryException e) {
			throw new IllegalStateException( "Cannot convert a native query to a typed query", e );
		}
	}

	@Override
	@Nonnull
	public <T> SelectionQuery<T> withEntityGraph(@Nonnull EntityGraph<T> graph) {
		throw new IllegalSelectQueryException( "Not a HQL query", getQueryString() );
	}

	@Override
	@Nonnull
	public <T> SelectionQueryImplementor<T> withResultSetMapping(
			@Nonnull jakarta.persistence.sql.ResultSetMapping<T> mapping) {
		errorIfNotSelectForSure();
		final var query = new NativeQueryImpl<>( this, mapping );
		query.applyEntityMappingLockMode( mapping );
		return query;
	}

	private void applyEntityMappingLockMode(jakarta.persistence.sql.ResultSetMapping<?> mapping) {
		if ( mapping instanceof EntityMapping<?> entityMapping ) {
			final var lockMode = LockMode.fromJpaLockMode( entityMapping.lockMode() );
			if ( lockMode.greaterThan( LockMode.READ ) ) {
				setHibernateLockMode( lockMode );
			}
		}
	}

	@Override
	@Nullable
	public PessimisticLockScope getLockScope() {
		//noinspection removal
		return queryOptions.getLockOptions().getLockScope();
	}

	@Override
	protected void applyReadOnlyHint(String hintName, Object value) {
		if ( isNotSelectForSure() ) {
			throw new IllegalArgumentException( "Read-only is not relevant for non-select NativeQuery" );
		}
		super.applyReadOnlyHint( hintName, value );
	}

	@Override
	protected void applyFetchSizeHint(String hintName, Object value) {
		if ( isNotSelectForSure() ) {
			throw new IllegalArgumentException( "Fetch-size is not relevant for non-select NativeQuery" );
		}
		super.applyFetchSizeHint( hintName, value );
	}

	@Override
	protected void applyResultCachingHint(String hintName, Object value) {
		if ( isNotSelectForSure() ) {
			throw new IllegalArgumentException( "Result-caching is not relevant for non-select NativeQuery" );
		}
		super.applyResultCachingHint( hintName, value );
	}

	@Override
	protected void applyResultCacheModeHint(String hintName, Object value) {
		if ( isNotSelectForSure() ) {
			throw new IllegalArgumentException( "Result-caching is not relevant for non-select NativeQuery" );
		}
		super.applyResultCacheModeHint( hintName, value );
	}

	@Override
	protected void applyResultCachingRetrieveModeHint(String hintName, Object value) {
		if ( isNotSelectForSure() ) {
			throw new IllegalArgumentException( "Result-caching is not relevant for non-select NativeQuery" );
		}
		super.applyResultCachingRetrieveModeHint( hintName, value );
	}

	@Override
	protected void applyResultCachingStoreModeHint(String hintName, Object value) {
		if ( isNotSelectForSure() ) {
			throw new IllegalArgumentException( "Result-caching is not relevant for non-select NativeQuery" );
		}
		super.applyResultCachingStoreModeHint( hintName, value );
	}

	@Override
	protected void applyResultCachingRegionHint(String hintName, Object value) {
		if ( isNotSelectForSure() ) {
			throw new IllegalArgumentException( "Result-caching is not relevant for non-select NativeQuery" );
		}
		super.applyResultCachingRegionHint( hintName, value );
	}

	@Override
	protected void applyEntityGraphHint(GraphSemantic graphSemantic, Object value, String hintName) {
		throw new HibernateException( "A native SQL query cannot use EntityGraphs" );
	}

	@Override
	protected void applyEnabledFetchProfileHint(String hintName, Object value) {
		if ( isNotSelectForSure() ) {
			throw new IllegalArgumentException( "Fetch-profile is not relevant for non-select NativeQuery" );
		}
		super.applyEnabledFetchProfileHint( hintName, value );
	}

	@Override
	protected void applyLockTimeoutHint(String hintName, Object value) {
		if ( isNotSelectForSure() ) {
			throw new IllegalArgumentException( "Locking is not relevant for non-select NativeQuery" );
		}
		super.applyLockTimeoutHint( hintName, value );
		super.applyLockTimeoutHint( hintName, value );
	}

	@Override
	protected void applyFollowOnStrategyHint(Object value) {
		if ( isNotSelectForSure() ) {
			throw new IllegalArgumentException( "Locking is not relevant for non-select NativeQuery" );
		}
		super.applyFollowOnStrategyHint( value );
	}

	@Override
	@Nonnull
	public <T> NativeQueryImplementor<T> setTupleTransformer(@Nonnull TupleTransformer<T> transformer) {
		errorIfNotSelectForSure();
		queryOptions.setTupleTransformer( transformer );
		automaticTupleTransformer = null;
		//noinspection unchecked
		return (NativeQueryImplementor<T>) this;
	}

	@Override
	@Nonnull
	public NativeQueryImplementor<R> setResultListTransformer(@Nonnull ResultListTransformer<R> transformer) {
		errorIfNotSelectForSure();
		queryOptions.setResultListTransformer( transformer );
		return this;
	}

	private boolean startsWithSelect() {
		if ( startsWithSelect == null ) {
			startsWithSelect = sqlString.toLowerCase( Locale.ROOT ).startsWith( "select " );
		}
		return startsWithSelect;
	}


	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Execution

	@Override
	public boolean isQueryPlanCacheable() {
		return true;
	}

	@Override
	protected boolean requiresTransaction() {
		return isNotSelectForSure()
			|| super.requiresTransaction();
	}

	@Override
	protected boolean resolveJdbcParameterTypeIfNecessary() {
		return true;
	}

	@Override
	protected void prepareForExecution() {
		final var spaces = getSynchronizedQuerySpaces();
		if ( spaces == null || spaces.isEmpty() ) {
			// We need to flush. The query itself is not required to execute in a
			// transaction; if there is no transaction, the flush would throw a
			// TransactionRequiredException which would potentially break existing
			// apps, so we only do the flush if a transaction is in progress.
			if ( shouldFlush() ) {
				getSession().flush();
			}
			// Reset the callback before every execution
			resetCallback();
		}
		// Otherwise, the application specified query spaces via the Hibernate
		// SynchronizeableQuery and so the query will already perform a partial
		// flush according to the defined query spaces - no need for a full flush.
	}

	/*
	 * Used by Hibernate Reactive
	 */
	protected boolean shouldFlush() {
		if ( getSession().isTransactionInProgress() ) {
			return switch ( getQueryOptions().getQueryFlushMode() ) {
				case FLUSH -> true;
				case NO_FLUSH -> false;
				case DEFAULT -> switch ( session.getHibernateFlushMode() ) {
					// The JPA spec requires that we auto-flush before native queries
					case AUTO -> getSessionFactory().getSessionFactoryOptions().isJpaBootstrap();
					case ALWAYS -> true;
					default -> false;
				};
			};
		}
		else {
			return false;
		}
	}

	@Override
	@Nonnull
	public List<R> getResultList() {
		return executeQuery( this::doList );
	}

	private List<R> doList() {
		return resolveSelectQueryPlan().performList( this );
	}

	@Override
	public long getResultCount() {
		final var context = new DelegatingDomainQueryExecutionContext(this) {
			@Override
			public QueryOptions getQueryOptions() {
				return QueryOptions.NONE;
			}

			@Override
			@Nullable
			public Class<?> getResultType() {
				// The result type of this query is not that of its count query
				return null;
			}
		};
		return createCountQueryPlan().executeQuery( context, SingleResultConsumer.instance() );
	}

	@Override
	@Nonnull
	public ScrollableResults<R> scroll(@Nonnull ScrollMode scrollMode) {
		return executeQuery( scrollMode, this::doScroll );
	}

	private ScrollableResults<R> doScroll(ScrollMode scrollMode) {
		return resolveSelectQueryPlan().performScroll( scrollMode, this );
	}

	@Override
	public int execute() {
		return executeMutation( this::doExecute );
	}

	private int doExecute() {
		return resolveNonSelectQueryPlan().executeUpdate( this );
	}

	@Override @SuppressWarnings("removal")
	public int executeUpdate() {
		return execute();
	}

	@Override
	@Nonnull
	public KeyedResultList<R> getKeyedResultList(@Nonnull KeyedPage<R> page) {
		throw new UnsupportedOperationException("native queries do not support key-based pagination");
	}

	protected SelectQueryPlan<R> resolveSelectQueryPlan() {
		final var mapping = resultSetMapping();
		checkResultType( resultType, mapping );
		final int parameterStartPosition = parameterStartPosition();
		if ( isCacheableQuery() ) {
			return getInterpretationCache().resolveSelectQueryPlan(
					selectInterpretationsKey( mapping, parameterStartPosition ),
					key -> createQueryPlan( key.getResultSetMapping(), key.getStartPosition() )
			);
		}
		else {
			return createQueryPlan( mapping, parameterStartPosition );
		}
	}

	private int parameterStartPosition() {
		final var jdbcServices = getSessionFactory().getJdbcServices();
		final var limit = getQueryOptions().getLimit();
		if ( !isStandardRenderer( jdbcServices.getParameterMarkerStrategy() ) && hasLimit( limit ) ) {
			final var limitHandler = jdbcServices.getDialect().getLimitHandler();
			// A non-standard parameter marker strategy is in use, and the limit handler wants to bind parameters
			// before the main parameters. This requires recording the start position in the cache key
			// because the generated SQL depends on this information
			return limitHandler.parameterPositionStart(
					new PaginationRequest(
							sqlString,
							limit.getFirstRow(),
							limit.getMaxRows(),
							-1,
							null
					)
			);
		}
		else {
			return 1;
		}
	}

	private ResultSetMapping resultSetMapping() {
		// Resolve implicit JDBC results using the construction type, which may differ from
		// the caller's requested type. Constructor projections keep the columns implicit.
		if ( resultMappingType != null
				&& resultSetMapping.isDynamic()
				&& resultSetMapping.getNumberOfResultBuilders() == 0 ) {
			final var sessionFactory = getSessionFactory();
			final var mapping = resolveResultSetMapping( originalSqlString, true, sessionFactory );
			final var metamodel = getMappingMetamodel();
			if ( metamodel.isEntityClass( resultMappingType ) ) {
				mapping.addResultBuilder(
						Builders.entityCalculated( unqualify( resultMappingType.getName() ), resultMappingType.getName(),
								LockMode.READ, sessionFactory ) );
			}
			else if ( !isResultTypeAlwaysAllowed( resultMappingType )
					&& (!isClass( resultMappingType ) || hasJavaTypeDescriptor( resultMappingType )) ) {
				mapping.addResultBuilder( Builders.resultClassBuilder( resultMappingType, metamodel ) );
			}
			return mapping;
		}
		else {
			return resultSetMapping;
		}
	}

	private NativeSelectQueryPlan<R> createQueryPlan(ResultSetMapping resultSetMapping, int parameterStartPosition) {
		final NativeSelectQueryDefinition<R> queryDefinition = new NativeSelectQueryDefinition<>() {
			final String sqlString = expandParameterLists( parameterStartPosition );

			@Override
			public String getSqlString() {
				return sqlString;
			}

			@Override
			public boolean isCallable() {
				return false;
			}

			@Override
			public List<ParameterOccurrence> getQueryParameterOccurrences() {
				return parameterOccurrences;
			}

			@Override
			public ResultSetMapping getResultSetMapping() {
				return resultSetMapping;
			}

			@Override
			public Set<String> getAffectedTableNames() {
				return querySpaces;
			}
		};
		return getNativeQueryInterpreter().createQueryPlan( queryDefinition, getSessionFactory() );
	}

	/*
	 * Used by Hibernate Reactive
	 */
	protected NativeSelectQueryPlan<Long> createCountQueryPlan() {
		final NativeSelectQueryDefinition<Long> queryDefinition = new NativeSelectQueryDefinition<>() {
			final BasicType<Long> longType = getTypeConfiguration().getBasicTypeForJavaType(Long.class);
			final String sqlString = expandParameterLists( 1 );

			@Override
			public String getSqlString() {
				return "select count(*) from (" + sqlString + ") a_";
			}

			@Override
			public boolean isCallable() {
				return false;
			}

			@Override
			public List<ParameterOccurrence> getQueryParameterOccurrences() {
				return parameterOccurrences;
			}

			@Override
			public ResultSetMapping getResultSetMapping() {
				final var mapping = new ResultSetMappingImpl( "", true );
				mapping.addResultBuilder( new DynamicResultBuilderBasicStandard( 1, longType ) );
				return mapping;
			}

			@Override
			public Set<String> getAffectedTableNames() {
				return querySpaces;
			}
		};
		return getNativeQueryInterpreter().createQueryPlan( queryDefinition, getSessionFactory() );
	}

	private NativeQueryInterpreter getNativeQueryInterpreter() {
		return getSessionFactory().getQueryEngine().getNativeQueryInterpreter();
	}

	protected String expandParameterLists(int parameterStartPosition) {
		return NativeQueryParameterListHelper.expandParameterLists(
				sqlString,
				parameterOccurrences,
				parameterBindings,
				getSessionFactory(),
				parameterStartPosition
		);
	}

	private SelectInterpretationsKey selectInterpretationsKey(ResultSetMapping mapping, int parameterStartPosition) {
		// The cached plan retains parameter occurrences, so preserve their names and positions in the key.
		return new SelectInterpretationsKey(
				originalSqlString,
				mapping,
				getSynchronizedQuerySpaces(),
				parameterStartPosition
		);
	}

	private boolean isCacheableQuery() {
		// todo (6.0): unless we move the limit rendering from DeferredResultSetAccess to NativeSelectQueryPlanImpl
		//  we don't need to consider the limit here at all because that is applied on demand.
		//  It certainly is better for performance to include the limit early, but then we might trash the cache
//		if ( hasLimit( query.getQueryOptions().getLimit() ) ) {
//			return false;
//		}

		// For now, don't cache plans that have parameter lists
		return !parameterBindings.hasAnyMultiValuedBindings();
	}

	private boolean hasLimit(Limit limit) {
		return limit != null && !limit.isEmpty();
	}

	private BasicTypeRegistry getBasicTypeRegistry() {
		return getTypeConfiguration().getBasicTypeRegistry();
	}

	protected QueryInterpretationCache getInterpretationCache() {
		return getInterpretationCache( getSession() );
	}

	// Called by Hibernate Reactive
	protected NonSelectQueryPlan resolveNonSelectQueryPlan() {
		final var cacheKey = generateNonSelectInterpretationsKey();
		if ( cacheKey != null ) {
			final var queryPlan = getInterpretationCache().getNonSelectQueryPlan( cacheKey );
			if ( queryPlan != null ) {
				return queryPlan;
			}
		}

		final String sqlString = expandParameterLists( 1 );
		final var queryPlan = createNonSelectQueryPlan( sqlString, querySpaces, parameterOccurrences );
		if ( cacheKey != null ) {
			getInterpretationCache().cacheNonSelectQueryPlan( cacheKey, queryPlan );
		}
		return queryPlan;
	}

	// Used by Hibernate Reactive to create its own instance of NonSelectQueryPlan
	protected NonSelectQueryPlan createNonSelectQueryPlan(String sqlString, Set<String> querySpaces, List<ParameterOccurrence> parameterOccurrences) {
		return new NativeNonSelectQueryPlanImpl( sqlString, querySpaces, parameterOccurrences );
	}

	protected NonSelectInterpretationsKey generateNonSelectInterpretationsKey() {
		// todo (6.0) - should this account for query spaces in determining "cacheable"?
		return isCacheableQuery()
				? new NonSelectInterpretationsKey( getQueryString(), getSynchronizedQuerySpaces() )
				: null;
	}

	@Override
	public void addResultTypeClass(@Nonnull Class<?> resultClass) {
		assert resultSetMapping.getNumberOfResultBuilders() == 0;
		registerBuilder( Builders.resultClassBuilder( resultClass, getSessionFactory().getMappingMetamodel() ) );
	}

	@Override
	@Nonnull
	public NativeQueryImplementor<R> addScalar(@Nonnull String columnAlias) {
		return registerBuilder( Builders.scalar( columnAlias ) );
	}

	public NativeQueryImplementor<R> addScalar(int position, Class<?> type) {
		return registerBuilder( Builders.scalar( position, getBasicTypeRegistry().getRegisteredType( type ) ) );
	}

	protected NativeQueryImplementor<R> registerBuilder(ResultBuilder builder) {
		resultSetMapping.addResultBuilder( builder );
		return this;
	}

	@Override
	@Nonnull
	public NativeQuery<R> addScalar(@Nonnull String columnAlias, @Nonnull @SuppressWarnings("rawtypes") BasicTypeReference type) {
		return registerBuilder( Builders.scalar( columnAlias,
				getBasicTypeRegistry().resolve( (BasicTypeReference<?>) type ) ) );
	}

	@Override
	@Nonnull
	public NativeQueryImplementor<R> addScalar(@Nonnull String columnAlias, @Nonnull @SuppressWarnings("rawtypes") BasicDomainType type) {
		return registerBuilder( Builders.scalar( columnAlias, (BasicType<?>) type ) );
	}

	@Override
	@Nonnull
	public NativeQueryImplementor<R> addScalar(@Nonnull String columnAlias, @Nonnull @SuppressWarnings("rawtypes") Class javaType) {
		@SuppressWarnings("unchecked")
		final BasicType<?> basicType = getBasicTypeRegistry().getRegisteredType( javaType );
		return basicType != null
				? registerBuilder( Builders.scalar( columnAlias, basicType ) )
				: registerBuilder( Builders.scalar( columnAlias, javaType, getSessionFactory() ) );
	}

	@Override
	@Nonnull
	public <C> NativeQueryImplementor<R> addScalar(
			@Nonnull String columnAlias,
			@Nonnull Class<C> jdbcJavaType,
			@Nonnull AttributeConverter<?, C> converter) {
		return registerBuilder( Builders.converted( columnAlias, jdbcJavaType, converter, getSessionFactory() ) );
	}

	@Override
	@Nonnull
	public <O, J> NativeQueryImplementor<R> addScalar(
			@Nonnull String columnAlias,
			@Nonnull Class<O> domainJavaType,
			@Nonnull Class<J> jdbcJavaType,
			@Nonnull AttributeConverter<O, J> converter) {
		return registerBuilder( Builders.converted( columnAlias, domainJavaType, jdbcJavaType, converter, getSessionFactory() ) );
	}

	@Override
	@Nonnull
	public <C> NativeQueryImplementor<R> addScalar(
			@Nonnull String columnAlias,
			@Nonnull Class<C> relationalJavaType,
			@Nonnull Class<? extends AttributeConverter<?, C>> converter) {
		return registerBuilder( Builders.converted( columnAlias, relationalJavaType, converter, getSessionFactory() ) );
	}

	@Override
	@Nonnull
	public <O, J> NativeQueryImplementor<R> addScalar(
			@Nonnull String columnAlias,
			@Nonnull Class<O> domainJavaType,
			@Nonnull Class<J> jdbcJavaType,
			@Nonnull Class<? extends AttributeConverter<O, J>> converterJavaType) {
		return registerBuilder( Builders.converted( columnAlias, domainJavaType, jdbcJavaType, converterJavaType, getSessionFactory() ) );
	}

	@Override
	@Nonnull
	public <J> InstantiationResultNode<J> addInstantiation(@Nonnull Class<J> targetJavaType) {
		final DynamicResultBuilderInstantiation<J> builder =
				Builders.instantiation( targetJavaType, getSessionFactory() );
		registerBuilder( builder );
		return builder;
	}

	@Override
	@Nonnull
	public NativeQueryImplementor<R> addAttributeResult(
			@Nonnull String columnAlias,
			@Nonnull @SuppressWarnings("rawtypes") Class entityJavaType,
			@Nonnull String attributePath) {
		return addAttributeResult( columnAlias, entityJavaType.getName(), attributePath );
	}

	@Override
	@Nonnull
	public NativeQueryImplementor<R> addAttributeResult(
			@Nonnull String columnAlias,
			@Nonnull String entityName,
			@Nonnull String attributePath) {
		registerBuilder( Builders.attributeResult( columnAlias, entityName, attributePath, getSessionFactory() ) );
		return this;
	}

	@Override
	@Nonnull
	public NativeQueryImplementor<R> addAttributeResult(
			@Nonnull String columnAlias,
			@Nonnull @SuppressWarnings("rawtypes") SingularAttribute attribute) {
		registerBuilder( Builders.attributeResult( columnAlias, attribute, getSessionFactory() ) );
		return this;
	}

	@Override
	@Nonnull
	public DynamicResultBuilderEntityStandard addRoot(@Nonnull String tableAlias, @Nonnull String entityName) {
		final var resultBuilder = Builders.entity( tableAlias, entityName, getSessionFactory() );
		resultSetMapping.addResultBuilder( resultBuilder );
		entityMappingTypeByTableAlias.put( tableAlias, resultBuilder.getEntityMapping() );
		return resultBuilder;
	}

	@Override
	@Nonnull
	public DynamicResultBuilderEntityStandard addRoot(@Nonnull String tableAlias, @Nonnull @SuppressWarnings("rawtypes") Class entityType) {
		return addRoot( tableAlias, entityType.getName() );
	}

	@Override
	@Nonnull
	public NativeQueryImplementor<R> addEntity(@Nonnull String entityName) {
		return addEntity( unqualify( entityName ), entityName );
	}

	@Override
	@Nonnull
	public NativeQueryImplementor<R> addEntity(@Nonnull String tableAlias, @Nonnull String entityName) {
		final var builder = Builders.entityCalculated( tableAlias, entityName, getSessionFactory() );
		entityMappingTypeByTableAlias.put( tableAlias, builder.getEntityMapping() );
		registerBuilder( builder );
		return this;
	}

	@Override
	@Nonnull
	public NativeQueryImplementor<R> addEntity(@Nonnull String tableAlias, @Nonnull String entityName, @Nullable LockMode lockMode) {
		final var builder = Builders.entityCalculated( tableAlias, entityName, lockMode, getSessionFactory() );
		entityMappingTypeByTableAlias.put( tableAlias, builder.getEntityMapping() );
		registerBuilder( builder );
		return this;
	}

	@Override
	@Nonnull
	public NativeQueryImplementor<R> addEntity(@Nonnull @SuppressWarnings("rawtypes") Class entityType) {
		return addEntity( entityType.getName() );
	}

	@Override
	@Nonnull
	public NativeQueryImplementor<R> addEntity(@Nonnull Class<R> entityType, @Nullable LockMode lockMode) {
		return addEntity( unqualify( entityType.getName() ), entityType.getName(), lockMode);
	}

	@Override
	@Nonnull
	public NativeQueryImplementor<R> addEntity(@Nonnull String tableAlias, @Nonnull @SuppressWarnings("rawtypes") Class entityClass) {
		return addEntity( tableAlias, entityClass.getName() );
	}

	@Override
	@Nonnull
	public NativeQueryImplementor<R> addEntity(@Nonnull String tableAlias, @Nonnull @SuppressWarnings("rawtypes") Class entityClass, @Nullable LockMode lockMode) {
		return addEntity( tableAlias, entityClass.getName(), lockMode );
	}

	@Override
	@Nonnull
	public FetchReturn addFetch(@Nonnull String tableAlias, @Nonnull String ownerTableAlias, @Nonnull String joinPropertyName) {
		final var subPart = entityMappingTypeByTableAlias.get( ownerTableAlias ).findSubPart( joinPropertyName );
		addEntityMappingType( tableAlias, subPart );
		final var fetchBuilder = Builders.fetch( tableAlias, ownerTableAlias, (Fetchable) subPart );
		resultSetMapping.addLegacyFetchBuilder( fetchBuilder );
		return fetchBuilder;
	}

	private void addEntityMappingType(String tableAlias, ModelPart part) {
		if ( part instanceof PluralAttributeMapping pluralAttributeMapping ) {
			final var partMappingType = pluralAttributeMapping.getElementDescriptor().getPartMappingType();
			if ( partMappingType instanceof EntityMappingType entityMappingType ) {
				entityMappingTypeByTableAlias.put( tableAlias, entityMappingType );
			}
		}
		else if ( part instanceof EntityAssociationMapping entityAssociationMapping ) {
			entityMappingTypeByTableAlias.put( tableAlias, entityAssociationMapping.asEntityMappingType() );
		}
		else if ( part instanceof EmbeddedAttributeMapping ) {
			throw new UnsupportedOperationException();
		}
	}

	@Override
	@Nonnull
	public NativeQueryImplementor<R> addJoin(@Nonnull String tableAlias, @Nonnull String path) {
		createFetchJoin( tableAlias, path );
		return this;
	}

	private FetchReturn createFetchJoin(String tableAlias, String path) {
		final int loc = path.indexOf( '.' );
		if ( loc < 0 ) {
			throw new PathException( "Not a property path '" + path + "'" );
		}
		final String ownerTableAlias = path.substring( 0, loc );
		final String joinedPropertyName = path.substring( loc + 1 );
		return addFetch( tableAlias, ownerTableAlias, joinedPropertyName );
	}

	@Override
	@Nonnull
	public NativeQueryImplementor<R> addJoin(@Nonnull String tableAlias, @Nonnull String ownerTableAlias, @Nonnull String joinPropertyName) {
		addFetch( tableAlias, ownerTableAlias, joinPropertyName );
		return this;
	}

	@Override
	@Nonnull
	public NativeQueryImplementor<R> addJoin(@Nonnull String tableAlias, @Nonnull String path, @Nullable LockMode lockMode) {
		createFetchJoin( tableAlias, path ).setLockMode( lockMode );
		return this;
	}

	@Override
	@Nonnull
	public Collection<String> getSynchronizedQuerySpaces() {
		return querySpaces;
	}


	@Override
	@Nonnull
	public NativeQueryImplementor<R> addSynchronizedQuerySpace(@Nonnull String querySpace) {
		addQuerySpaces( querySpace );
		return this;
	}

	protected void addQuerySpaces(String... spaces) {
		if ( spaces != null ) {
			if ( querySpaces == null ) {
				querySpaces = new HashSet<>();
			}
			addAll( querySpaces, spaces );
		}
	}

	protected void addQuerySpaces(Serializable... spaces) {
		if ( spaces != null ) {
			if ( querySpaces == null ) {
				querySpaces = new HashSet<>();
			}
			addAll( querySpaces, (String[]) spaces );
		}
	}

	@Override
	@Nonnull
	public NativeQueryImplementor<R> addSynchronizedEntityName(@Nonnull String entityName) {
		addQuerySpaces( getMappingMetamodel().getEntityDescriptor( entityName ).getQuerySpaces() );
		return this;
	}

	@Override
	@Nonnull
	public NativeQueryImplementor<R> addSynchronizedEntityClass(@Nonnull @SuppressWarnings("rawtypes") Class entityClass) {
		addQuerySpaces( getMappingMetamodel().getEntityDescriptor( entityClass ).getQuerySpaces() );
		return this;
	}

	@Override
	@Nonnull
	public NativeQueryImplementor<R> setQueryFlushMode(@Nonnull QueryFlushMode queryFlushMode) {
		getQueryOptions().setQueryFlushMode( queryFlushMode );
		return this;
	}

	@Override
	@Nonnull
	public NativeQueryImplementor<R> addOption(@Nonnull TypedQuery.Option option) {
		OptionsHelper.applyOption( this, option );
		return this;
	}

	@Override
	@Nonnull
	public NativeQueryImplementor<R> addOption(@Nonnull Statement.Option option) {
		OptionsHelper.applyOption( this, option );
		return this;
	}

	@Override
	@SuppressWarnings("rawtypes")
	@Nonnull
	public Set getOptions() {
		return OptionsHelper.getTypedQueryOptions( getQueryOptions() );
	}

	@Override
	@Nonnull
	public NativeQueryImplementor<R> setFlushMode(@Nullable FlushModeType flushModeType) {
		super.setFlushMode( flushModeType );
		return this;
	}

	@Override
	@Nonnull
	public NativeQueryImplementor<R> setCacheMode(@Nullable CacheMode cacheMode) {
		errorIfNotSelectForSure();
		queryOptions.setCacheMode( cacheMode );
		return this;
	}

	@Override
	@Nonnull
	public NativeQueryImplementor<R> setCacheRetrieveMode(@Nonnull CacheRetrieveMode cacheRetrieveMode) {
		errorIfNotSelectForSure();
		super.setCacheRetrieveMode( cacheRetrieveMode );
		return this;
	}

	@Override
	@Nonnull
	public NativeQueryImplementor<R> setCacheStoreMode(@Nonnull CacheStoreMode cacheStoreMode) {
		errorIfNotSelectForSure();
		super.setCacheStoreMode( cacheStoreMode );
		return this;
	}

	@Override
	@Nonnull
	public NativeQueryImplementor<R> setTimeout(@Nullable Integer timeout) {
		if ( timeout == null ) {
			timeout = -1;
		}
		super.setTimeout( (int) timeout );
		return this;
	}

	@Override
	@Nonnull
	public NativeQueryImplementor<R> setCacheable(boolean cacheable) {
		errorIfNotSelectForSure();
		queryOptions.setResultCachingEnabled( cacheable );
		return this;
	}

	@Override
	@Nonnull
	public NativeQueryImplementor<R> setCacheRegion(@Nullable String cacheRegion) {
		errorIfNotSelectForSure();
		queryOptions.setResultCacheRegionName( cacheRegion );
		return this;
	}

	@Override
	@Nonnull
	public NativeQueryImplementor<R> setQueryPlanCacheable(boolean queryPlanCacheable) {
		queryOptions.setQueryPlanCachingEnabled( queryPlanCacheable );
		return this;
	}

	@Override
	@Nonnull
	public NativeQueryImplementor<R> setTimeout(int timeout) {
		super.setTimeout( timeout );
		return this;
	}

	@Override
	@Nonnull
	public NativeQueryImplementor<R> setFetchSize(int fetchSize) {
		errorIfNotSelectForSure();
		queryOptions.setFetchSize( fetchSize );
		return this;
	}

	@Override
	@Nonnull
	public NativeQueryImplementor<R> setReadOnly(boolean readOnly) {
		errorIfNotSelectForSure();
		queryOptions.setReadOnly( readOnly );
		return this;
	}

	@Override
	@Nonnull
	public NativeQueryImplementor<R> setComment(@Nullable String comment) {
		super.setComment( comment );
		return this;
	}

	@Override
	@Nonnull
	public NativeQueryImplementor<R> addQueryHint(@Nonnull String hint) {
		super.addQueryHint( hint );
		return this;
	}

	@Override @Deprecated
	@Nonnull
	public NativeQueryImplementor<R> setEntityGraph(@Nonnull EntityGraph<? super R> entityGraph) {
		throw new UnsupportedOperationException( "EntityGraphs are not supported for native queries" );
	}

	@Override @Deprecated
	@SuppressWarnings("removal")
	@Nonnull
	public NativeQueryImplementor<R> setEntityGraph(@Nonnull EntityGraph<? super R> graph, @Nonnull GraphSemantic semantic) {
		throw new UnsupportedOperationException( "EntityGraphs are not supported for native queries" );
	}

	@Override
	protected void collectHints(Map<String, Object> hints) {
		super.collectHints( hints );
		//noinspection removal
		putIfNotNull( hints, HINT_NATIVE_LOCK_MODE, queryOptions.getLockOptions().getLockMode() );
	}

	protected void applySynchronizeSpacesHint(Object value) {
		applySynchronizeSpace( value );
	}

	protected void applySynchronizeSpace(Object value) {
		if ( value instanceof String string ) {
			addSynchronizedQuerySpace( string );
		}
		else if ( value instanceof Class<?> clazz ) {
			addSynchronizedEntityClass( clazz );
		}
		else if ( value instanceof Object[] array ) {
			for ( Object element : array ) {
				applySynchronizeSpace( element );
			}
		}
		else if ( value instanceof Iterable<?> iterable ) {
			for ( Object element : iterable ) {
				applySynchronizeSpace( element );
			}
		}
	}

	@Override
	@Nonnull
	public NativeQueryImplementor<R> setParameter(@Nonnull String name, @Nullable Object value) {
		super.setParameter( name, value );
		return this;
	}

	@Override
	@Nonnull
	public <P> NativeQueryImplementor<R> setParameter(@Nonnull String name, @Nullable P value, @Nonnull Class<P> javaTypeClass) {
		super.setParameter( name, value, javaTypeClass );
		return this;
	}

	@Override
	@Nonnull
	public <P> NativeQueryImplementor<R> setParameter(@Nonnull String name, @Nullable P value, @Nonnull Type<P> type) {
		super.setParameter( name, value, type );
		return this;
	}

	@SuppressWarnings("deprecation")
	@Override @Deprecated
	@Nonnull
	public NativeQueryImplementor<R> setParameter(@Nonnull String name, @Nullable Calendar value, @Nonnull TemporalType temporalType) {
		super.setParameter( name, value, temporalType );
		return this;
	}

	@Override @Deprecated @SuppressWarnings("deprecation")
	@Nonnull
	public NativeQueryImplementor<R> setParameter(@Nonnull String name, @Nullable Instant value, @Nonnull TemporalType temporalType) {
		super.setParameter( name, value, temporalType );
		return this;
	}

	@Override @Deprecated @SuppressWarnings("deprecation")
	@Nonnull
	public NativeQueryImplementor<R> setParameter(@Nonnull String name, @Nullable Date value, @Nonnull TemporalType temporalType) {
		super.setParameter( name, value, temporalType );
		return this;
	}

	@Override
	@Nonnull
	public NativeQueryImplementor<R> setParameter(int position, @Nullable Object value) {
		super.setParameter( position, value );
		return this;
	}

	@Override
	@Nonnull
	public NativeQueryImplementor<R> setParameters(@Nonnull Object... arguments) {
		super.setParameters( arguments );
		return this;
	}

	@Override
	@Nonnull
	public <P> NativeQueryImplementor<R> setParameter(int position, @Nullable P value, @Nonnull Class<P> javaTypeClass) {
		super.setParameter( position, value, javaTypeClass );
		return this;
	}

	@Override
	@Nonnull
	public <P> NativeQueryImplementor<R> setParameter(int position, @Nullable P value, @Nonnull Type<P> type) {
		super.setParameter( position, value, type );
		return this;
	}

	@Override @Deprecated @SuppressWarnings("deprecation")
	@Nonnull
	public NativeQueryImplementor<R> setParameter(int position, @Nullable Instant value, @Nonnull TemporalType temporalType) {
		super.setParameter( position, value, temporalType );
		return this;
	}

	@Override @Deprecated @SuppressWarnings("deprecation")
	@Nonnull
	public NativeQueryImplementor<R> setParameter(int position, @Nullable Calendar value, @Nonnull TemporalType temporalType) {
		super.setParameter( position, value, temporalType );
		return this;
	}

	@Override @Deprecated @SuppressWarnings("deprecation")
	@Nonnull
	public NativeQueryImplementor<R> setParameter(int position, @Nullable Date value, @Nonnull TemporalType temporalType) {
		super.setParameter( position, value, temporalType );
		return this;
	}

	@Override
	@Nonnull
	public <P> NativeQueryImplementor<R> setParameter(@Nonnull QueryParameter<P> parameter, @Nullable P value) {
		super.setParameter( parameter, value );
		return this;
	}

	@Override
	@Nonnull
	public <P> NativeQueryImplementor<R> setParameter(@Nonnull QueryParameter<P> parameter, @Nullable P value, @Nonnull Class<P> javaTypeClass) {
		super.setParameter( parameter, value, javaTypeClass );
		return this;
	}

	@Override
	@Nonnull
	public <P> NativeQueryImplementor<R> setParameter(@Nonnull QueryParameter<P> parameter, @Nullable P value, @Nonnull Type<P> type) {
		super.setParameter( parameter, value, type );
		return this;
	}

	@Override
	@Nonnull
	public <P> NativeQueryImplementor<R> setParameter(@Nonnull Parameter<P> parameter, @Nullable P value) {
		super.setParameter( parameter, value );
		return this;
	}

	@Override @Deprecated @SuppressWarnings("deprecation")
	@Nonnull
	public NativeQueryImplementor<R> setParameter(@Nonnull Parameter<Calendar> param, @Nullable Calendar value, @Nonnull TemporalType temporalType) {
		super.setParameter( param, value, temporalType );
		return this;
	}

	@Override @Deprecated @SuppressWarnings("deprecation")
	@Nonnull
	public NativeQueryImplementor<R> setParameter(@Nonnull Parameter<Date> param, @Nullable Date value, @Nonnull TemporalType temporalType) {
		super.setParameter( param, value, temporalType );
		return this;
	}

	@Override
	@Nonnull
	public <P> NativeQueryImplementor<R> setConvertedParameter(@Nonnull String name, @Nullable P value, @Nonnull Class<? extends AttributeConverter<P, ?>> converterClass) {
		super.setConvertedParameter( name, value, converterClass );
		return this;
	}

	@Override
	@Nonnull
	public <P> NativeQueryImplementor<R> setConvertedParameter(int position, @Nullable P value, @Nonnull Class<? extends AttributeConverter<P, ?>> converterClass) {
		super.setConvertedParameter( position, value, converterClass );
		return this;
	}

	@Override
	@Nonnull
	public NativeQueryImplementor<R> setParameterList(@Nonnull String name, @Nonnull @SuppressWarnings("rawtypes") Collection values) {
		super.setParameterList( name, values );
		return this;
	}

	@Override
	@Nonnull
	public <P> NativeQueryImplementor<R> setParameterList(@Nonnull String name, @Nonnull Collection<? extends P> values, @Nonnull Class<P> javaTypeClass) {
		super.setParameterList( name, values, javaTypeClass );
		return this;
	}

	@Override
	@Nonnull
	public <P> NativeQueryImplementor<R> setParameterList(@Nonnull String name, @Nonnull Collection<? extends P> values, @Nonnull Type<P> type) {
		super.setParameterList( name, values, type );
		return this;
	}

	@Override
	@Nonnull
	public NativeQueryImplementor<R> setParameterList(@Nonnull String name, @Nonnull Object[] values) {
		super.setParameterList( name, values );
		return this;
	}

	@Override
	@Nonnull
	public <P> NativeQueryImplementor<R> setParameterList(@Nonnull String name, @Nonnull P[] values, @Nonnull Class<P> javaTypeClass) {
		super.setParameterList( name, values, javaTypeClass );
		return this;
	}

	@Override
	@Nonnull
	public <P> NativeQueryImplementor<R> setParameterList(@Nonnull String name, @Nonnull P[] values, @Nonnull Type<P> type) {
		super.setParameterList( name, values, type );
		return this;
	}

	@Override
	@Nonnull
	public NativeQueryImplementor<R> setParameterList(int position, @Nonnull @SuppressWarnings("rawtypes") Collection values) {
		super.setParameterList( position, values );
		return this;
	}

	@Override
	@Nonnull
	public <P> NativeQueryImplementor<R> setParameterList(int position, @Nonnull Collection<? extends P> values, @Nonnull Class<P> javaTypeClass) {
		super.setParameterList( position, values, javaTypeClass );
		return this;
	}

	@Override
	@Nonnull
	public <P> NativeQueryImplementor<R> setParameterList(int position, @Nonnull Collection<? extends P> values, @Nonnull Type<P> type) {
		super.setParameterList( position, values, type );
		return this;
	}

	@Override
	@Nonnull
	public NativeQueryImplementor<R> setParameterList(int position, @Nonnull Object[] values) {
		super.setParameterList( position, values );
		return this;
	}

	@Override
	@Nonnull
	public <P> NativeQueryImplementor<R> setParameterList(int position, @Nonnull P[] values, @Nonnull Class<P> javaTypeClass) {
		super.setParameterList( position, values, javaTypeClass );
		return this;
	}

	@Override
	@Nonnull
	public <P> NativeQueryImplementor<R> setParameterList(int position, @Nonnull P[] values, @Nonnull Type<P> type) {
		super.setParameterList( position, values, type );
		return this;
	}

	@Override
	@Nonnull
	public <P> NativeQueryImplementor<R> setParameterList(@Nonnull QueryParameter<P> parameter, @Nonnull Collection<? extends P> values) {
		super.setParameterList( parameter, values );
		return this;
	}

	@Override
	@Nonnull
	public <P> NativeQueryImplementor<R> setParameterList(@Nonnull QueryParameter<P> parameter, @Nonnull Collection<? extends P> values, @Nonnull Class<P> javaTypeClass) {
		super.setParameterList( parameter, values, javaTypeClass );
		return this;
	}

	@Override
	@Nonnull
	public <P> NativeQueryImplementor<R> setParameterList(@Nonnull QueryParameter<P> parameter, @Nonnull Collection<? extends P> values, @Nonnull Type<P> type) {
		super.setParameterList( parameter, values, type );
		return this;
	}

	@Override
	@Nonnull
	public <P> NativeQueryImplementor<R> setParameterList(@Nonnull QueryParameter<P> parameter, @Nonnull P[] values) {
		super.setParameterList( parameter, values );
		return this;
	}

	@Override
	@Nonnull
	public <P> NativeQueryImplementor<R> setParameterList(@Nonnull QueryParameter<P> parameter, @Nonnull P[] values, @Nonnull Class<P> javaTypeClass) {
		super.setParameterList( parameter, values, javaTypeClass );
		return this;
	}

	@Override
	@Nonnull
	public <P> NativeQueryImplementor<R> setParameterList(@Nonnull QueryParameter<P> parameter, @Nonnull P[] values, @Nonnull Type<P> type) {
		super.setParameterList( parameter, values, type );
		return this;
	}

	@Override
	@Nonnull
	public NativeQueryImplementor<R> setProperties(@Nonnull @SuppressWarnings("rawtypes") Map map) {
		super.setProperties( map );
		return this;
	}

	@Override
	@Nonnull
	public NativeQueryImplementor<R> setProperties(@Nonnull Object bean) {
		super.setProperties( bean );
		return this;
	}

	@Override
	@Nonnull
	public NativeQueryImplementor<R> setMaxResults(int maxResults) {
		queryOptions.getLimit().setMaxRows( maxResults );
		return this;
	}

	@Override
	@Nonnull
	public NativeQueryImplementor<R> setFirstResult(int startPosition) {
		queryOptions.getLimit().setFirstRow( startPosition );
		return this;
	}


	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Hints
	@Override
	@Nonnull
	public NativeQueryImplementor<R> setHint(@Nonnull String hintName, @Nullable Object value) {
		super.setHint( hintName, value );
		return this;
	}

	/// Called for cases where a ResultSetMapping was not explicitly provided by the application.
	/// If the implicit result type is not an entity class, apply a "tuple transformation"
	/// to handle construction of that type.
	private void handleImplicitResultSetMapping(SharedSessionContractImplementor session) {
		if ( resultMappingType != null && !session.getFactory().getMappingMetamodel().isEntityClass( resultMappingType ) ) {
			setTupleTransformerForResultType( resultMappingType );
		}
	}

	/// Called for cases where a ResultSetMapping (in some form) was explicitly provided by the application.
	/// If there was also an explicit resultType (which is not an entity class), we apply
	/// a "tuple transformation" for the resultType.
	private void handleExplicitResultSetMapping() {
		if ( resultType != null ) {
			if ( isResultTypeAlwaysAllowed( resultType ) ) {
				setTupleTransformerForResultType( resultType );
			}
			else {
				checkResultType( resultType, resultSetMapping );
			}
		}
	}

	private void checkResultType(Class<?> resultType, ResultSetMapping resultSetMapping) {
		// resultType can be null if any of the deprecated methods were used to create the query
		if ( resultType != null && !isResultTypeAlwaysAllowed( resultType )) {
			switch ( resultSetMapping.getNumberOfResultBuilders() ) {
				case 0:
					if ( !resultSetMapping.isDynamic() ) {
						throw new IllegalArgumentException( "Named query exists, but did not specify a resultClass" );
					}
					break;
				case 1:
					final var actualResultJavaType = resultSetMapping.getResultBuilders().get( 0 ).getJavaType();
					checkResultType( resultType, actualResultJavaType );
					break;
				default:
					// The return type has to be a class with an appropriate constructor,
					// i.e. one whose parameter types match the types of the result builders.
					// If no such constructor is found, throw an IAE
					if ( !validConstructorFoundForResultType( resultType, resultSetMapping ) ) {
						throw new IllegalArgumentException(
								"The return type for a multivalued result set mapping should be Object[], Map, List, or Tuple"
								+ " or it must have an appropriate constructor"
						);
					}
			}
		}
	}

	private void checkResultType(Class<?> expectedResultType, Class<?> actualResultType) {
		if ( expectedResultType != null && actualResultType != null
				&& !boxedType( expectedResultType ).isAssignableFrom( boxedType( actualResultType ) ) ) {
			throw buildIncompatibleException( expectedResultType, actualResultType );
		}
	}

	private boolean validConstructorFoundForResultType(Class<?> resultType, ResultSetMapping resultSetMapping) {
		// TODO: Only one constructor with the right number of parameters is allowed
		//       (see NativeQueryConstructorTransformer) so we should validate that
		outer: for ( var constructor : resultType.getConstructors() ) {
			if ( constructor.getParameterCount() == resultSetMapping.getNumberOfResultBuilders() ) {
				final var resultBuilders = resultSetMapping.getResultBuilders();
				final var paramTypes = constructor.getParameterTypes();
				for ( int i = 0; i < resultBuilders.size(); i++ ) {
					if ( !constructorParameterMatches( resultBuilders.get( i ), paramTypes[i] ) ) {
						continue outer;
					}
				}
				return true;
			}
		}
		return false;
	}

	private static boolean constructorParameterMatches(ResultBuilder resultBuilder, Class<?> paramType) {
		return resultBuilder.getJavaType() == canonicalize( paramType );
	}

	private <T> void setBindValues(QueryParameter<?> parameter, QueryParameterBinding<T> binding) {
		final var parameterBinding = parameterBindings.getBinding( binding.getQueryParameter() );
		parameterBinding.setType( binding.getType() );
		if ( !binding.isBound() ) {
			return;
		}
		final var explicitTemporalPrecision = binding.getExplicitTemporalPrecision();
		if ( explicitTemporalPrecision != null ) {
			if ( binding.isMultiValued() ) {
				parameterBinding.setBindValues( binding.getBindValues(), explicitTemporalPrecision );
			}
			else {
				parameterBinding.setBindValue( binding.getBindValue(), explicitTemporalPrecision );
			}
		}
		else {
			final var bindType = binding.getBindType();
			if ( binding.isMultiValued() ) {
				parameterBinding.setBindValues( binding.getBindValues(), bindType );
			}
			else {
				parameterBinding.setBindValue( binding.getBindValue(), bindType );
			}
		}
		parameterBinding.setType( binding.getType() );
	}

	protected <T> void setTupleTransformerForResultType(Class<T> resultClass) {
		final var tupleTransformer = determineTupleTransformerForResultType( resultClass );
		if ( tupleTransformer != null ) {
			setTupleTransformer( tupleTransformer );
			automaticTupleTransformer = tupleTransformer;
		}
	}

	/**
	 * If the result type of the query is {@link Tuple}, {@link Map}, {@link List},
	 * or any record or class type with an appropriate constructor which is NOT a
	 * registered basic type, then we attempt to repackage the result tuple as an
	 * instance of the result type using an appropriate {@link TupleTransformer}.
	 *
	 * @param resultClass The requested result type of the query
	 * @return A {@link TupleTransformer} responsible for repackaging the result type
	 */
	protected @Nullable TupleTransformer<?> determineTupleTransformerForResultType(Class<?> resultClass) {
		if ( Tuple.class.equals( resultClass ) ) {
			return NativeQueryTupleTransformer.INSTANCE;
		}
		else if ( Map.class.equals( resultClass ) ) {
			return NativeQueryMapTransformer.INSTANCE;
		}
		else if ( List.class.equals( resultClass ) ) {
			return NativeQueryListTransformer.INSTANCE;
		}
		else if ( Object[].class.equals( resultClass ) ) {
			return NativeQueryArrayTransformer.INSTANCE;
		}
		else if ( isConstructorResultType( resultClass, getTypeConfiguration() ) ) {
			// not a basic type, so something we can attempt
			// to instantiate to repackage the results
			return new NativeQueryConstructorTransformer<>( resultClass );
		}
		return null;
	}

	private static boolean isConstructorResultType(Class<?> resultClass, TypeConfiguration typeConfiguration) {
		// TODO: this is extremely fragile and probably a bug
		return resultClass != Object.class
				&& isClass( resultClass )
				&& !hasJavaTypeDescriptor( resultClass, typeConfiguration );
	}

	private <T> boolean hasJavaTypeDescriptor(Class<T> resultClass) {
		return hasJavaTypeDescriptor( resultClass, getTypeConfiguration() );
	}

	private static boolean hasJavaTypeDescriptor(Class<?> resultClass, TypeConfiguration typeConfiguration) {
		final JavaType<?> descriptor = typeConfiguration.getJavaTypeRegistry().findDescriptor( resultClass );
		return descriptor != null && descriptor.getClass() != UnknownBasicJavaType.class;
	}

	private static QueryInterpretationCache getInterpretationCache(SharedSessionContractImplementor session) {
		return session.getFactory().getQueryEngine().getInterpretationCache();
	}
}
