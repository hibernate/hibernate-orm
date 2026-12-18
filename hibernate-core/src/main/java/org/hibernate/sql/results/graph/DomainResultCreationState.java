package org.hibernate.sql.results.graph;

import java.util.function.Function;
import java.util.function.Supplier;

import org.hibernate.Incubating;
import org.hibernate.engine.FetchTiming;
import org.hibernate.metamodel.mapping.AssociationKey;
import org.hibernate.metamodel.mapping.EmbeddableDiscriminatorMapping;
import org.hibernate.metamodel.mapping.EmbeddableMappingType;
import org.hibernate.metamodel.mapping.EntityDiscriminatorMapping;
import org.hibernate.metamodel.mapping.EntityIdentifierMapping;
import org.hibernate.metamodel.mapping.EntityMappingType;
import org.hibernate.metamodel.mapping.ForeignKeyDescriptor;
import org.hibernate.metamodel.mapping.ModelPart;
import org.hibernate.spi.EntityIdentifierNavigablePath;
import org.hibernate.spi.NavigablePath;
import org.hibernate.sql.ast.spi.creation.SqlAliasBaseManager;
import org.hibernate.sql.ast.spi.creation.SqlAstCreationState;
import org.hibernate.sql.ast.spi.query.select.QuerySpec;
import org.hibernate.sql.results.graph.basic.BasicFetch;
import org.hibernate.sql.results.graph.embeddable.EmbeddableResultGraphNode;
import org.hibernate.sql.results.graph.entity.EntityResultGraphNode;

import static org.hibernate.query.results.internal.ResultsHelper.attributeName;

/**
 * Contains state related to building {@link DomainResult} and
 * {@link Fetch} graphs
 *
 * @author Steve Ebersole
 */
@Incubating(since = "6.0", group = "result-processing")
@org.hibernate.SPI({ org.hibernate.SPI.Role.USE, org.hibernate.SPI.Role.IMPLEMENT })
public interface DomainResultCreationState {
	/**
	 * Whether forcing the selection of the identifier is
	 * in effect for this creation
	 */
	default boolean forceIdentifierSelection(){
		return true;
	}

	/**
	 * The underlying state for SQL AST creation
	 */
	SqlAstCreationState getSqlAstCreationState();

	/**
	 * Access to the SQL alias helper
	 */
	default SqlAliasBaseManager getSqlAliasBaseManager() {
		return (SqlAliasBaseManager) getSqlAstCreationState().getSqlAliasBaseGenerator();
	}

	/**
	 * Registers a circularity detection key
	 */
	default boolean registerVisitedAssociationKey(AssociationKey circularityKey) {
		return false;
	}

	/**
	 * Removes the registration of a circularity detection key
	 */
	default void removeVisitedAssociationKey(AssociationKey circularityKey){
	}

	/**
	 * Checks whether the given circularityKey is registered
	 */
	default boolean isAssociationKeyVisited(AssociationKey circularityKey){
		return false;
	}

	/**
	 * Is this state accepting circularity detection keys?
	 */
	default boolean isRegisteringVisitedAssociationKeys(){
		return false;
	}

	/**
	 * Resolve the ModelPart associated with a given NavigablePath.  More specific ModelParts should be preferred - e.g.
	 * the SingularAssociationAttributeMapping rather than just the EntityTypeMapping for the associated type
	 */
	ModelPart resolveModelPart(NavigablePath navigablePath);

	default Fetch visitIdentifierFetch(EntityResultGraphNode fetchParent) {
		final EntityIdentifierMapping identifierMapping = fetchParent.getReferencedMappingContainer()
				.getIdentifierMapping();
		return fetchParent.generateFetchableFetch(
				identifierMapping,
				new EntityIdentifierNavigablePath( fetchParent.getNavigablePath(), attributeName( identifierMapping ) ),
				FetchTiming.IMMEDIATE,
				true,
				null,
				this
		);
	}

	default BasicFetch<?> visitDiscriminatorFetch(EntityResultGraphNode fetchParent) {
		final EntityMappingType entityDescriptor = fetchParent.getEntityValuedModelPart().getEntityMappingType();
		final EntityDiscriminatorMapping discriminatorMapping = entityDescriptor.getDiscriminatorMapping();
		// No need to fetch the discriminator if this type does not have subclasses
		if ( discriminatorMapping != null && entityDescriptor.hasSubclasses() ) {
			return discriminatorMapping.generateFetch(
					fetchParent,
					fetchParent.getNavigablePath().append( EntityDiscriminatorMapping.DISCRIMINATOR_ROLE_NAME ),
					FetchTiming.IMMEDIATE,
					true,
					null,
					this
			);
		}
		else {
			return null;
		}
	}

	default BasicFetch<?> visitEmbeddableDiscriminatorFetch(EmbeddableResultGraphNode fetchParent, boolean nested) {
		final EmbeddableMappingType embeddableType = fetchParent.getReferencedMappingType();
		final EmbeddableDiscriminatorMapping discriminatorMapping = embeddableType.getDiscriminatorMapping();
		if ( discriminatorMapping != null ) {
			final Function<FetchParent, BasicFetch<?>> fetchSupplier = fp -> discriminatorMapping.generateFetch(
					fp,
					fp.getNavigablePath().append( EntityDiscriminatorMapping.DISCRIMINATOR_ROLE_NAME ),
					FetchTiming.IMMEDIATE,
					true,
					null,
					this
			);
			if ( nested ) {
				return withNestedFetchParent( fetchParent, fetchSupplier );
			}
			else {
				return fetchSupplier.apply( fetchParent );
			}
		}
		else {
			return null;
		}
	}

	/**
	 * Visit fetches for the given parent.
	 *
	 * We walk fetches via the SqlAstCreationContext because each "context"
	 * will define differently what should be fetched (HQL versus load)
	 */
	/*
	 * todo (6.0) : centralize the implementation of this
	 * 		most of the logic in the impls of this is identical.  variations include:
	 * 				1) given a Fetchable, determine the FetchTiming and `selected`[1].  Tricky as functional
	 * 					interface because of the "composite return".
	 * 				2) given a Fetchable, determine the LockMode - currently not handled very well here; should consult `#getLockOptions`
	 * 						 - perhaps a functional interface accepting the FetchParent and Fetchable and returning the LockMode
	 *
	 * 			so something like:
	 * 				List<Fetch> visitFetches(
	 * 	 					FetchParent fetchParent,
	 * 	 					BiFunction<FetchParent,Fetchable,(FetchTiming,`selected`)> fetchOptionsResolver,
	 * 	 					BiFunction<FetchParent,Fetchable,LockMode> lockModeResolver)
	 *
	 * [1] `selected` refers to the named parameter in
	 * {@link Fetchable#generateFetch(FetchParent, org.hibernate.query.NavigablePath, org.hibernate.engine.FetchTiming, boolean, LockMode, String, DomainResultCreationState)}.
	 * For {@link org.hibernate.engine.FetchTiming#IMMEDIATE}, this boolean value indicates
	 * whether the values for the generated assembler/initializers are or should be available in
	 * the {@link JdbcValues} being processed.  For {@link org.hibernate.engine.FetchTiming#DELAYED} this
	 * parameter has no effect
	 *
	 * todo (6.0) : wrt the "trickiness" of `selected[1]`, that may no longer be an issue given how TableGroups
	 * 		are built/accessed.  Comes down to how we'd know whether to join fetch or select fetch.  Simply pass
	 * 		along FetchStyle?
	*/
	FetchList visitFetches(FetchParent fetchParent);

	default FetchList visitNestedFetches(FetchParent fetchParent) {
		return withNestedFetchParent( fetchParent, this::visitFetches );
	}

	<R> R withNestedFetchParent(FetchParent fetchParent, Function<FetchParent, R> action);

	/**
	 * Perform the given action, typically the creation of fetches, in the scope of the
	 * given correlated subquery of the current query. Within the action, every
	 * {@link org.hibernate.sql.ast.spi.query.select.SqlSelection} is added to the
	 * select clause of the subquery, and has a position in its select clause, every
	 * table group is registered in a scope which is not visible to the current query,
	 * and plural attributes are never joined.
	 *
	 * @throws UnsupportedOperationException if this creation state does not support it
	 *
	 * @see #isInSubquery()
	 *
	 * @since 8.1
	 */
	default <R> R withSubquery(QuerySpec subquery, Supplier<R> action) {
		throw new UnsupportedOperationException( "Subqueries are not supported by " + getClass().getSimpleName() );
	}

	/**
	 * Is the current action being performed {@linkplain #withSubquery in the scope of a subquery}?
	 *
	 * @since 8.1
	 */
	default boolean isInSubquery() {
		return false;
	}

	/**
	 * Whether the index of a list or array is read as it is stored, including
	 * its {@linkplain org.hibernate.annotations.ListIndexBase base}, as it is
	 * from the result of a native SQL query. Generated SQL selects the Java
	 * index instead.
	 *
	 * @since 8.1
	 */
	default boolean isListIndexReadAsStored() {
		return false;
	}

	boolean isResolvingCircularFetch();

	void setResolvingCircularFetch(boolean resolvingCircularFetch);

	/**
	 * Returns the part of the foreign key that is currently being resolved,
	 * or <code>null</code> if no foreign key is currently being resolved.
	 */
	ForeignKeyDescriptor.Nature getCurrentlyResolvingForeignKeyPart();

	void setCurrentlyResolvingForeignKeyPart(ForeignKeyDescriptor.Nature currentlyResolvingForeignKeySide);

	/**
	 * Register the fetch options applied by an entity graph to a fetch path.
	 */
	default void registerFetchOptions(
			NavigablePath fetchablePath,
			org.hibernate.engine.spi.FetchOptions fetchOptions) {
	}

	/**
	 * The fetch options applied by an entity graph to this fetch path.
	 */
	default org.hibernate.engine.spi.FetchOptions getFetchOptions(NavigablePath fetchablePath) {
		return org.hibernate.engine.spi.FetchOptions.NONE;
	}
}
