package org.hibernate.loader.ast.internal;

import java.util.ArrayList;
import java.util.List;

import org.hibernate.collection.spi.PersistentCollection;
import org.hibernate.dialect.sql.ast.spi.SqlAstTranslationRequest;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.metamodel.mapping.PluralAttributeMapping;
import org.hibernate.query.spi.QueryOptions;
import org.hibernate.sql.ast.spi.AbstractSqlAstWalker;
import org.hibernate.sql.ast.spi.SqlAstNode;
import org.hibernate.sql.ast.spi.query.expression.JdbcLiteral;
import org.hibernate.sql.ast.spi.query.expression.JdbcParameter;
import org.hibernate.sql.ast.spi.query.predicate.FilterPredicate;
import org.hibernate.sql.ast.spi.query.predicate.Junction;
import org.hibernate.sql.ast.spi.query.predicate.Predicate;
import org.hibernate.sql.ast.spi.query.select.QuerySpec;
import org.hibernate.sql.ast.spi.query.select.SelectStatement;
import org.hibernate.sql.ast.spi.transform.ExpressionReplacementWalker;
import org.hibernate.sql.exec.internal.BaseExecutionContext;
import org.hibernate.sql.exec.internal.JdbcParameterBindingsImpl;
import org.hibernate.sql.exec.internal.JdbcParameterImpl;
import org.hibernate.sql.exec.spi.JdbcParametersList;
import org.hibernate.sql.results.internal.RowTransformerStandardImpl;
import org.hibernate.sql.results.spi.ListResultsConsumer;

/// Loads a requested collection fetch subtree for the owners actually selected.
/// The immutable single-key template is expanded once for the complete result page.
public final class CollectionLoaderSelectedKeys {
	private final PluralAttributeMapping attribute;
	private final SelectStatement template;
	private final JdbcParametersList keyParameters;
	private final Junction keyRestrictions = new Junction();
	private final Junction commonRestrictions = new Junction();

	public CollectionLoaderSelectedKeys(
			PluralAttributeMapping attribute,
			SelectStatement template,
			JdbcParametersList keyParameters
	) {
		this.attribute = attribute;
		this.template = template;
		this.keyParameters = keyParameters;
		partitionRestrictions( template.getQuerySpec().getWhereClauseRestrictions() );
	}

	public void load(List<PersistentCollection<?>> collections, SharedSessionContractImplementor session) {
		load( collections, session, false );
	}

	private void load(
			List<PersistentCollection<?>> collections,
			SharedSessionContractImplementor session,
			boolean forceInline
	) {
		if ( collections.isEmpty() ) {
			return;
		}
		final var factory = session.getFactory();
		final var source = template.getQuerySpec();
		final var query = new QuerySpec( true );
		source.getFromClause().visitRoots( query.getFromClause()::addRoot );
		query.getSelectClause().getSqlSelections().addAll( source.getSelectClause().getSqlSelections() );
		if ( source.hasSortSpecifications() ) {
			source.getSortSpecifications().forEach( query::addSortSpecification );
		}
		final var bindings = new JdbcParameterBindingsImpl( collections.size() * keyParameters.size() );
		final var keys = new Junction( Junction.Nature.DISJUNCTION );
		final int parameterLimit = factory.getJdbcServices().getDialect().getParameterLimits().parameterCountLimit();
		// Large pages must not turn into one statement per owner. JDBC literals are
		// rendered by the dialect, including quoting and conversion of key values.
		final boolean inline = forceInline
				|| parameterLimit > 0 && collections.size() * keyParameters.size() >= parameterLimit;
		for ( var collection : collections ) {
			final var keyBindings = new JdbcParameterBindingsImpl( keyParameters.size() );
			keyBindings.registerParametersForEachJdbcValue(
					collection.getKey(),
					attribute.getKeyDescriptor(),
					keyParameters,
					session
			);
			keys.add( new ExpressionReplacementWalker() {
				@Override
				@SuppressWarnings("unchecked")
				protected <X extends SqlAstNode> X replaceExpression(X expression) {
					if ( expression instanceof JdbcParameter parameter ) {
						final var binding = keyBindings.getBinding( parameter );
						if ( binding != null ) {
							if ( inline ) {
								return (X) new JdbcLiteral<>( binding.getBindValue(), binding.getBindType() );
							}
							final var replacement = new JdbcParameterImpl( binding.getBindType() );
							bindings.addBinding( replacement, binding );
							return (X) replacement;
						}
					}
					return expression;
				}

				@Override
				public void visitFilterPredicate(FilterPredicate filter) {
					keepExpression( filter );
				}

				@Override
				public void visitFilterFragmentPredicate(FilterPredicate.FilterFragmentPredicate filter) {
					keepExpression( filter );
				}
			}.replaceExpressions( keyRestrictions ) );
		}
		query.applyPredicate( new Junction(
				Junction.Nature.CONJUNCTION,
				new ArrayList<>( commonRestrictions.getPredicates() ),
				null
		) );
		query.applyPredicate( keys );
		final var statement = new SelectStatement( query, template.getDomainResultDescriptors() );
		final var jdbc = factory.getJdbcServices();
		final var select = jdbc.getJdbcEnvironment().getSqlAstTranslatorFactory()
				.buildTranslator( new SqlAstTranslationRequest.Select( factory, statement ) )
				.translate( bindings, QueryOptions.NONE );
		if ( !inline && parameterLimit > 0 && select.getParameterBinders().size() > parameterLimit ) {
			// Filters may contribute parameters in addition to the selected keys.
			load( collections, session, true );
			return;
		}
		jdbc.getJdbcSelectExecutor().list(
				select,
				bindings,
				new BaseExecutionContext( session ),
				RowTransformerStandardImpl.instance(),
				ListResultsConsumer.UniqueSemantic.NONE
		);
	}

	private void partitionRestrictions(Predicate predicate) {
		if ( predicate instanceof Junction junction && junction.getNature() == Junction.Nature.CONJUNCTION ) {
			junction.getPredicates().forEach( this::partitionRestrictions );
		}
		else {
			final boolean[] usesKey = { false };
			predicate.accept( new AbstractSqlAstWalker() {
				@Override
				public void visitParameter(JdbcParameter parameter) {
					for ( int i = 0; i < keyParameters.size(); i++ ) {
						if ( keyParameters.get( i ) == parameter ) {
							usesKey[0] = true;
						}
					}
				}
			} );
			( usesKey[0] ? keyRestrictions : commonRestrictions ).add( predicate );
		}
	}
}
