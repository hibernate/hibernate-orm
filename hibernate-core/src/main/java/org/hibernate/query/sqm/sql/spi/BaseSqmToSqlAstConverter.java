package org.hibernate.query.sqm.sql.spi;

import jakarta.persistence.criteria.Predicate.BooleanOperator;
import jakarta.persistence.metamodel.SingularAttribute;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.hibernate.AssertionFailure;
import org.hibernate.FetchMethod;
import org.hibernate.HibernateException;
import org.hibernate.QueryException;
import org.hibernate.Internal;
import org.hibernate.LockMode;
import org.hibernate.SPI;
import org.hibernate.boot.spi.SessionFactoryOptions;
import org.hibernate.cfg.MappingSettings;
import org.hibernate.dialect.Dialect;
import org.hibernate.dialect.HSQLDialect;
import org.hibernate.dialect.function.TimestampaddFunction;
import org.hibernate.dialect.function.TimestampdiffFunction;
import org.hibernate.dialect.function.spi.WindowFunctionSupport;
import org.hibernate.engine.FetchStyle;
import org.hibernate.engine.FetchTiming;
import org.hibernate.engine.spi.FetchOptions;
import org.hibernate.engine.spi.LoadQueryInfluencers;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.generator.Generator;
import org.hibernate.id.BulkInsertionCapableIdentifierGenerator;
import org.hibernate.id.CompositeNestedGeneratedValueGenerator;
import org.hibernate.id.OptimizableGenerator;
import org.hibernate.id.enhanced.Optimizer;
import org.hibernate.spi.Stack;
import org.hibernate.spi.StandardStack;
import org.hibernate.loader.MultipleBagFetchException;
import org.hibernate.metamodel.CollectionClassification;
import org.hibernate.metamodel.MappingMetamodel;
import org.hibernate.metamodel.mapping.AssociationKey;
import org.hibernate.metamodel.mapping.BasicEntityIdentifierMapping;
import org.hibernate.metamodel.mapping.BasicValuedMapping;
import org.hibernate.metamodel.mapping.Bindable;
import org.hibernate.metamodel.mapping.CollectionPart;
import org.hibernate.metamodel.mapping.DiscriminatedAssociationModelPart;
import org.hibernate.metamodel.mapping.DiscriminatorConverter;
import org.hibernate.metamodel.mapping.DiscriminatorMapping;
import org.hibernate.metamodel.mapping.DiscriminatorValueDetails;
import org.hibernate.metamodel.mapping.EmbeddableMappingType;
import org.hibernate.metamodel.mapping.EmbeddableValuedModelPart;
import org.hibernate.metamodel.mapping.EntityAssociationMapping;
import org.hibernate.metamodel.mapping.EntityDiscriminatorMapping;
import org.hibernate.metamodel.mapping.EntityIdentifierMapping;
import org.hibernate.metamodel.mapping.EntityMappingType;
import org.hibernate.metamodel.mapping.EntityValuedModelPart;
import org.hibernate.metamodel.mapping.EntityVersionMapping;
import org.hibernate.metamodel.mapping.ForeignKeyDescriptor;
import org.hibernate.metamodel.mapping.JdbcMapping;
import org.hibernate.metamodel.mapping.JdbcMappingContainer;
import org.hibernate.metamodel.mapping.MappingModelExpressible;
import org.hibernate.metamodel.mapping.ModelPart;
import org.hibernate.metamodel.mapping.PluralAttributeMapping;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.metamodel.mapping.SelectableMappings;
import org.hibernate.metamodel.mapping.SqlExpressible;
import org.hibernate.metamodel.mapping.SqlTypedMapping;
import org.hibernate.metamodel.mapping.ValueMapping;
import org.hibernate.metamodel.mapping.ValuedModelPart;
import org.hibernate.metamodel.mapping.internal.BasicValuedCollectionPart;
import org.hibernate.metamodel.mapping.internal.EntityCollectionPart;
import org.hibernate.metamodel.mapping.internal.ManyToManyCollectionPart;
import org.hibernate.metamodel.mapping.internal.OneToManyCollectionPart;
import org.hibernate.metamodel.mapping.internal.SqlTypedMappingImpl;
import org.hibernate.metamodel.mapping.internal.ToOneAttributeMapping;
import org.hibernate.metamodel.mapping.ordering.spi.OrderByFragment;
import org.hibernate.metamodel.mapping.transform.spi.OpaqueColumnValueTransformer;
import org.hibernate.metamodel.model.domain.AnyMappingDomainType;
import org.hibernate.metamodel.model.domain.BasicDomainType;
import org.hibernate.metamodel.model.domain.EmbeddableDomainType;
import org.hibernate.metamodel.model.domain.EntityDomainType;
import org.hibernate.metamodel.model.domain.JpaMetamodel;
import org.hibernate.metamodel.model.domain.ManagedDomainType;
import org.hibernate.metamodel.model.domain.PersistentAttribute;
import org.hibernate.metamodel.model.domain.PluralPersistentAttribute;
import org.hibernate.metamodel.model.domain.ReturnableType;
import org.hibernate.metamodel.model.domain.internal.AnyDiscriminatorSqmPath;
import org.hibernate.metamodel.model.domain.internal.AnyDiscriminatorSqmPathSource;
import org.hibernate.metamodel.model.domain.internal.BasicSqmPathSource;
import org.hibernate.metamodel.model.domain.internal.CompositeSqmPathSource;
import org.hibernate.metamodel.model.domain.internal.EmbeddedSqmPathSource;
import org.hibernate.metamodel.model.domain.internal.EntityTypeImpl;
import org.hibernate.metamodel.model.domain.internal.TupleMappingModelExpressible;
import org.hibernate.metamodel.spi.MappingMetamodelImplementor;
import org.hibernate.persister.entity.DiscriminatorHelper;
import org.hibernate.persister.entity.EntityNameUse;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.query.SemanticException;
import org.hibernate.query.SortDirection;
import org.hibernate.query.TupleTransformer;
import org.hibernate.query.common.FetchClauseType;
import org.hibernate.query.common.TemporalUnit;
import org.hibernate.query.criteria.JpaCteCriteriaAttribute;
import org.hibernate.query.criteria.JpaPath;
import org.hibernate.query.criteria.JpaSearchOrder;
import org.hibernate.query.spi.QueryOptions;
import org.hibernate.query.spi.QueryParameterBinding;
import org.hibernate.query.spi.QueryParameterBindings;
import org.hibernate.query.spi.QueryParameterImplementor;
import org.hibernate.query.sqm.CastType;
import org.hibernate.query.sqm.ComparisonOperator;
import org.hibernate.query.sqm.spi.DiscriminatorSqmPath;
import org.hibernate.query.sqm.InterpretationException;
import org.hibernate.query.sqm.spi.SqmBindableType;
import org.hibernate.query.sqm.spi.SqmExpressible;
import org.hibernate.query.sqm.spi.SqmPathSource;
import org.hibernate.query.sqm.spi.SqmQuerySource;
import org.hibernate.query.sqm.UnaryArithmeticOperator;
import org.hibernate.query.sqm.function.AbstractSqmFunctionDescriptor;
import org.hibernate.query.sqm.function.AbstractSqmSelfRenderingFunctionDescriptor;
import org.hibernate.query.sqm.function.SelfRenderingAggregateFunctionSqlAstExpression;
import org.hibernate.query.sqm.function.SelfRenderingFunctionSqlAstExpression;
import org.hibernate.query.sqm.function.SelfRenderingSqmFunction;
import org.hibernate.query.sqm.function.SqmFunctionRegistry;
import org.hibernate.query.sqm.internal.CollectionFetchPaginationHelper;
import org.hibernate.query.sqm.internal.SqmCollectionFetchValidator;
import org.hibernate.query.sqm.mutation.internal.PooledSequenceInsert;
import org.hibernate.query.sqm.mutation.internal.SqmMutationStrategyHelper;
import org.hibernate.query.sqm.produce.function.internal.PatternRenderer;
import org.hibernate.query.sqm.spi.BaseSemanticQueryWalker;
import org.hibernate.query.sqm.spi.SqmCreationHelper;
import org.hibernate.query.sqm.sql.internal.AnyDiscriminatorPathInterpretation;
import org.hibernate.query.sqm.sql.internal.AdditionalInsertValues;
import org.hibernate.query.sqm.sql.internal.AsWrappedExpression;
import org.hibernate.query.sqm.sql.internal.BasicValuedPathInterpretation;
import org.hibernate.query.sqm.sql.internal.CollectionFetchPaginationQueryTransformer;
import org.hibernate.query.sqm.sql.internal.ResultRowIdentifierQueryTransformer;
import org.hibernate.query.sqm.sql.internal.DiscriminatedAssociationPathInterpretation;
import org.hibernate.query.sqm.sql.internal.DiscriminatorPathInterpretation;
import org.hibernate.sql.ast.spi.result.DomainResultProducer;
import org.hibernate.query.sqm.sql.internal.EmbeddableValuedExpression;
import org.hibernate.query.sqm.sql.internal.EmbeddableValuedPathInterpretation;
import org.hibernate.query.sqm.sql.internal.EntityValuedPathInterpretation;
import org.hibernate.query.sqm.sql.internal.ForeignKeyAssignment;
import org.hibernate.query.sqm.sql.internal.NonAggregatedCompositeValuedPathInterpretation;
import org.hibernate.query.sqm.sql.internal.PluralValuedSimplePathInterpretation;
import org.hibernate.query.sqm.sql.internal.QueryGroupResultRowIdentifier;
import org.hibernate.query.sqm.sql.internal.SqlAstProcessingStateImpl;
import org.hibernate.query.sqm.sql.internal.SqlAstQueryNodeProcessingStateImpl;
import org.hibernate.query.sqm.sql.internal.SqlAstQueryPartProcessingStateImpl;
import org.hibernate.query.sqm.sql.internal.SqmAliasedNodeCollector;
import org.hibernate.query.sqm.sql.internal.SqmMapEntryResult;
import org.hibernate.query.sqm.sql.internal.SqmParameterInterpretation;
import org.hibernate.sql.ast.spi.query.PathInterpretation;
import org.hibernate.query.sqm.tree.spi.SqmDmlStatement;
import org.hibernate.query.sqm.tree.spi.SqmJoinType;
import org.hibernate.query.sqm.tree.spi.SqmStatement;
import org.hibernate.query.sqm.tree.spi.SqmTypedNode;
import org.hibernate.query.sqm.tree.spi.SqmVisitableNode;
import org.hibernate.query.sqm.tree.spi.cte.SqmCteContainer;
import org.hibernate.query.sqm.tree.spi.cte.SqmCteStatement;
import org.hibernate.query.sqm.tree.spi.cte.SqmCteTable;
import org.hibernate.query.sqm.tree.spi.cte.SqmCteTableColumn;
import org.hibernate.query.sqm.tree.spi.delete.SqmDeleteStatement;
import org.hibernate.query.sqm.tree.spi.domain.AbstractSqmSpecificPluralPartPath;
import org.hibernate.query.sqm.tree.spi.domain.NonAggregatedCompositeSimplePath;
import org.hibernate.query.sqm.tree.spi.domain.SqmAnyValuedSimplePath;
import org.hibernate.query.sqm.tree.spi.domain.SqmBasicValuedSimplePath;
import org.hibernate.query.sqm.tree.spi.domain.SqmCorrelatedRootJoin;
import org.hibernate.query.sqm.tree.spi.domain.SqmCorrelation;
import org.hibernate.query.sqm.tree.spi.domain.SqmCteRoot;
import org.hibernate.query.sqm.tree.spi.domain.SqmDerivedRoot;
import org.hibernate.query.sqm.tree.spi.domain.SqmElementAggregateFunction;
import org.hibernate.query.sqm.tree.spi.domain.SqmEmbeddedValuedSimplePath;
import org.hibernate.query.sqm.tree.spi.domain.SqmEntityValuedSimplePath;
import org.hibernate.query.sqm.tree.spi.domain.SqmFkExpression;
import org.hibernate.query.sqm.tree.spi.domain.SqmFunctionPath;
import org.hibernate.query.sqm.tree.spi.domain.SqmFunctionRoot;
import org.hibernate.query.sqm.tree.spi.domain.SqmIndexAggregateFunction;
import org.hibernate.query.sqm.tree.spi.domain.SqmIndexedCollectionAccessPath;
import org.hibernate.query.sqm.tree.spi.domain.SqmMapEntryReference;
import org.hibernate.query.sqm.tree.spi.domain.SqmPath;
import org.hibernate.query.sqm.tree.spi.domain.SqmPluralPartJoin;
import org.hibernate.query.sqm.tree.spi.domain.SqmPluralValuedSimplePath;
import org.hibernate.query.sqm.tree.spi.domain.SqmSimplePath;
import org.hibernate.query.sqm.tree.spi.domain.SqmTreatedFrom;
import org.hibernate.query.sqm.tree.spi.domain.SqmTreatedPath;
import org.hibernate.query.sqm.tree.spi.expression.AsWrapperSqmExpression;
import org.hibernate.query.sqm.tree.spi.expression.Conversion;
import org.hibernate.query.sqm.tree.spi.expression.JpaCriteriaParameter;
import org.hibernate.query.sqm.tree.spi.expression.SqmAliasedNodeRef;
import org.hibernate.query.sqm.tree.spi.expression.SqmAny;
import org.hibernate.query.sqm.tree.spi.expression.SqmAnyDiscriminatorValue;
import org.hibernate.query.sqm.tree.spi.expression.SqmBinaryArithmetic;
import org.hibernate.query.sqm.tree.spi.expression.SqmByUnit;
import org.hibernate.query.sqm.tree.spi.expression.SqmCaseSearched;
import org.hibernate.query.sqm.tree.spi.expression.SqmCaseSimple;
import org.hibernate.query.sqm.tree.spi.expression.SqmCastTarget;
import org.hibernate.query.sqm.tree.spi.expression.SqmCoalesce;
import org.hibernate.query.sqm.tree.spi.expression.SqmCollation;
import org.hibernate.query.sqm.tree.spi.expression.SqmCollectionSize;
import org.hibernate.query.sqm.tree.spi.expression.SqmDistinct;
import org.hibernate.query.sqm.tree.spi.expression.SqmDurationUnit;
import org.hibernate.query.sqm.tree.spi.expression.SqmEnumLiteral;
import org.hibernate.query.sqm.tree.spi.expression.SqmEvery;
import org.hibernate.query.sqm.tree.spi.expression.SqmExpression;
import org.hibernate.query.sqm.tree.spi.expression.SqmExpressionHelper;
import org.hibernate.query.sqm.tree.spi.expression.SqmExtractUnit;
import org.hibernate.query.sqm.tree.spi.expression.SqmFieldLiteral;
import org.hibernate.query.sqm.tree.spi.expression.SqmFormat;
import org.hibernate.query.sqm.tree.spi.expression.SqmFunction;
import org.hibernate.query.sqm.tree.spi.expression.SqmHqlNumericLiteral;
import org.hibernate.query.sqm.tree.spi.expression.SqmJpaCriteriaParameterWrapper;
import org.hibernate.query.sqm.tree.spi.expression.SqmLiteral;
import org.hibernate.query.sqm.tree.spi.expression.SqmLiteralEmbeddableType;
import org.hibernate.query.sqm.tree.spi.expression.SqmLiteralEntityType;
import org.hibernate.query.sqm.tree.spi.expression.SqmLiteralNull;
import org.hibernate.query.sqm.tree.spi.expression.SqmModifiedSubQueryExpression;
import org.hibernate.query.sqm.tree.spi.expression.SqmNamedExpression;
import org.hibernate.query.sqm.tree.spi.expression.SqmNamedParameter;
import org.hibernate.query.sqm.tree.spi.expression.SqmOver;
import org.hibernate.query.sqm.tree.spi.expression.SqmOverflow;
import org.hibernate.query.sqm.tree.spi.expression.SqmParameter;
import org.hibernate.query.sqm.tree.spi.expression.SqmParameterizedEntityType;
import org.hibernate.query.sqm.tree.spi.expression.SqmPositionalParameter;
import org.hibernate.query.sqm.tree.spi.expression.SqmSetReturningFunction;
import org.hibernate.query.sqm.tree.spi.expression.SqmStar;
import org.hibernate.query.sqm.tree.spi.expression.SqmSummarization;
import org.hibernate.query.sqm.tree.spi.expression.SqmToDuration;
import org.hibernate.query.sqm.tree.spi.expression.SqmTrimSpecification;
import org.hibernate.query.sqm.tree.spi.expression.SqmTuple;
import org.hibernate.query.sqm.tree.spi.expression.SqmUnaryOperation;
import org.hibernate.query.sqm.tree.spi.from.SqmAttributeJoin;
import org.hibernate.query.sqm.tree.spi.from.SqmCrossJoin;
import org.hibernate.query.sqm.tree.spi.from.SqmCteJoin;
import org.hibernate.query.sqm.tree.spi.from.SqmDerivedJoin;
import org.hibernate.query.sqm.tree.spi.from.SqmEntityJoin;
import org.hibernate.query.sqm.tree.spi.from.SqmFrom;
import org.hibernate.query.sqm.tree.spi.from.SqmFromClause;
import org.hibernate.query.sqm.tree.spi.from.SqmFunctionJoin;
import org.hibernate.query.sqm.tree.spi.from.SqmJoin;
import org.hibernate.query.sqm.tree.spi.from.SqmRoot;
import org.hibernate.query.sqm.tree.spi.from.SqmTreatedAttributeJoin;
import org.hibernate.query.sqm.tree.spi.insert.SqmConflictClause;
import org.hibernate.query.sqm.tree.spi.insert.SqmInsertSelectStatement;
import org.hibernate.query.sqm.tree.spi.insert.SqmInsertStatement;
import org.hibernate.query.sqm.tree.spi.insert.SqmInsertValuesStatement;
import org.hibernate.query.sqm.tree.spi.insert.SqmValues;
import org.hibernate.query.sqm.tree.spi.predicate.SqmBetweenPredicate;
import org.hibernate.query.sqm.tree.spi.predicate.SqmBooleanExpressionPredicate;
import org.hibernate.query.sqm.tree.spi.predicate.SqmComparisonPredicate;
import org.hibernate.query.sqm.tree.spi.predicate.SqmEmptinessPredicate;
import org.hibernate.query.sqm.tree.spi.predicate.SqmExistsPredicate;
import org.hibernate.query.sqm.tree.spi.predicate.SqmGroupedPredicate;
import org.hibernate.query.sqm.tree.spi.predicate.SqmInListPredicate;
import org.hibernate.query.sqm.tree.spi.predicate.SqmInSubQueryPredicate;
import org.hibernate.query.sqm.tree.spi.predicate.SqmJunctionPredicate;
import org.hibernate.query.sqm.tree.spi.predicate.SqmLikePredicate;
import org.hibernate.query.sqm.tree.spi.predicate.SqmMemberOfPredicate;
import org.hibernate.query.sqm.tree.spi.predicate.SqmNegatedPredicate;
import org.hibernate.query.sqm.tree.spi.predicate.SqmNullnessPredicate;
import org.hibernate.query.sqm.tree.spi.predicate.SqmPredicate;
import org.hibernate.query.sqm.tree.spi.predicate.SqmTruthnessPredicate;
import org.hibernate.query.sqm.tree.spi.predicate.SqmWhereClause;
import org.hibernate.query.sqm.tree.spi.select.SqmAliasedNode;
import org.hibernate.query.sqm.tree.spi.select.SqmDynamicInstantiation;
import org.hibernate.query.sqm.tree.spi.select.SqmDynamicInstantiationTarget;
import org.hibernate.query.sqm.tree.spi.select.SqmJpaCompoundSelection;
import org.hibernate.query.sqm.tree.spi.select.SqmOrderByClause;
import org.hibernate.query.sqm.tree.spi.select.SqmQueryGroup;
import org.hibernate.query.sqm.tree.spi.select.SqmQueryPart;
import org.hibernate.query.sqm.tree.spi.select.SqmQuerySpec;
import org.hibernate.query.sqm.tree.spi.select.SqmSelectClause;
import org.hibernate.query.sqm.tree.spi.select.SqmSelectQuery;
import org.hibernate.query.sqm.tree.spi.select.SqmSelectStatement;
import org.hibernate.query.sqm.tree.spi.select.SqmSelectableNode;
import org.hibernate.query.sqm.tree.spi.select.SqmSelection;
import org.hibernate.query.sqm.tree.spi.select.SqmSortSpecification;
import org.hibernate.query.sqm.tree.spi.select.SqmSubQuery;
import org.hibernate.query.sqm.tree.spi.update.SqmSetClause;
import org.hibernate.query.sqm.tree.spi.update.SqmUpdateStatement;
import org.hibernate.dialect.sql.ast.spi.SyntheticTableGroupDescriptor;
import org.hibernate.dialect.sql.ast.spi.SyntheticTableGroupSupport;
import org.hibernate.dialect.type.spi.TemporalPreservation;
import org.hibernate.query.sqm.tuple.internal.AnonymousTupleEntityValuedModelPart;
import org.hibernate.query.sqm.tuple.internal.AnonymousTupleTableGroupProducer;
import org.hibernate.query.sqm.tuple.internal.AnonymousTupleType;
import org.hibernate.spi.EntityIdentifierNavigablePath;
import org.hibernate.spi.NavigablePath;
import org.hibernate.sql.ast.spi.translation.Clause;
import org.hibernate.sql.ast.spi.query.from.SqlAstJoinType;
import org.hibernate.sql.ast.spi.creation.SqlTreeCreationException;
import org.hibernate.sql.ast.internal.SqlTreeCreationLogger;
import org.hibernate.sql.ast.spi.creation.FromClauseAccess;
import org.hibernate.sql.ast.spi.creation.SqlAliasBaseConstant;
import org.hibernate.sql.ast.spi.creation.SqlAliasBaseGenerator;
import org.hibernate.sql.ast.spi.creation.SqlAliasBaseManager;
import org.hibernate.sql.ast.spi.creation.SqlAstCreationContext;
import org.hibernate.sql.ast.spi.creation.SqlAstCreationState;
import org.hibernate.sql.ast.spi.creation.SqlAstProcessingState;
import org.hibernate.sql.ast.spi.creation.SqlAstQueryNodeProcessingState;
import org.hibernate.sql.ast.spi.creation.SqlAstQueryPartProcessingState;
import org.hibernate.sql.ast.spi.creation.SqlExpressionResolver;
import org.hibernate.sql.ast.spi.query.select.SqlSelection;
import org.hibernate.sql.ast.spi.SqlAstNode;
import org.hibernate.sql.ast.spi.Statement;
import org.hibernate.sql.ast.spi.query.cte.CteColumn;
import org.hibernate.sql.ast.spi.query.cte.CteContainer;
import org.hibernate.sql.ast.spi.query.cte.CteObject;
import org.hibernate.sql.ast.spi.query.cte.CteStatement;
import org.hibernate.sql.ast.spi.query.cte.CteTable;
import org.hibernate.sql.ast.spi.query.cte.CteTableGroup;
import org.hibernate.sql.ast.spi.query.cte.SearchClauseSpecification;
import org.hibernate.sql.ast.spi.query.delete.DeleteStatement;
import org.hibernate.sql.ast.spi.query.expression.AliasedExpression;
import org.hibernate.sql.ast.spi.query.expression.Any;
import org.hibernate.sql.ast.spi.query.expression.BinaryArithmeticExpression;
import org.hibernate.sql.ast.spi.query.expression.CaseSearchedExpression;
import org.hibernate.sql.ast.spi.query.expression.CaseSimpleExpression;
import org.hibernate.sql.ast.spi.query.expression.CastTarget;
import org.hibernate.sql.ast.spi.query.expression.Collation;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.Distinct;
import org.hibernate.sql.ast.spi.query.expression.Duration;
import org.hibernate.sql.ast.spi.query.expression.DurationUnit;
import org.hibernate.sql.ast.spi.query.expression.EmbeddableTypeLiteral;
import org.hibernate.sql.ast.spi.query.expression.EntityTypeLiteral;
import org.hibernate.sql.ast.spi.query.expression.Every;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.expression.ExtractUnit;
import org.hibernate.sql.ast.spi.query.expression.Format;
import org.hibernate.sql.ast.spi.query.expression.JdbcLiteral;
import org.hibernate.sql.ast.spi.query.expression.JdbcParameter;
import org.hibernate.sql.ast.spi.query.expression.JdbcParameterFactory;
import org.hibernate.sql.ast.spi.query.expression.Literal;
import org.hibernate.sql.ast.spi.query.expression.ModifiedSubQueryExpression;
import org.hibernate.sql.ast.spi.query.expression.Over;
import org.hibernate.sql.ast.spi.query.expression.Overflow;
import org.hibernate.sql.ast.spi.query.expression.QueryLiteral;
import org.hibernate.sql.ast.spi.query.expression.QueryTransformer;
import org.hibernate.sql.ast.spi.query.expression.SelfRenderingExpression;
import org.hibernate.sql.ast.spi.query.expression.SelfRenderingSqlFragmentExpression;
import org.hibernate.sql.ast.spi.query.expression.SqlSelectionExpression;
import org.hibernate.sql.ast.spi.query.expression.SqlTuple;
import org.hibernate.sql.ast.spi.query.expression.SqlTupleContainer;
import org.hibernate.sql.ast.spi.query.expression.Star;
import org.hibernate.sql.ast.spi.query.expression.Summarization;
import org.hibernate.sql.ast.spi.query.expression.TrimSpecification;
import org.hibernate.sql.ast.spi.query.expression.UnaryOperation;
import org.hibernate.sql.ast.spi.query.expression.UnparsedNumericLiteral;
import org.hibernate.sql.ast.spi.query.from.CorrelatedPluralTableGroup;
import org.hibernate.sql.ast.spi.query.from.CorrelatedTableGroup;
import org.hibernate.sql.ast.spi.query.from.EmbeddableFunctionTableGroup;
import org.hibernate.sql.ast.spi.query.from.FromClause;
import org.hibernate.sql.ast.spi.query.from.FunctionTableGroup;
import org.hibernate.sql.ast.spi.query.from.NamedTableReference;
import org.hibernate.sql.ast.spi.query.from.PluralTableGroup;
import org.hibernate.sql.ast.spi.query.from.QueryPartTableGroup;
import org.hibernate.sql.ast.spi.query.from.QueryPartTableReference;
import org.hibernate.sql.ast.spi.query.from.StandardTableGroup;
import org.hibernate.sql.ast.spi.query.from.TableGroup;
import org.hibernate.sql.ast.spi.query.from.TableGroupJoin;
import org.hibernate.sql.ast.spi.query.from.TableGroupJoinProducer;
import org.hibernate.sql.ast.spi.query.insert.ConflictClause;
import org.hibernate.sql.ast.spi.query.insert.InsertSelectStatement;
import org.hibernate.sql.ast.spi.query.insert.InsertStatement;
import org.hibernate.sql.ast.spi.query.insert.Values;
import org.hibernate.sql.ast.spi.query.predicate.BetweenPredicate;
import org.hibernate.sql.ast.spi.query.predicate.BooleanExpressionPredicate;
import org.hibernate.sql.ast.spi.query.predicate.ComparisonPredicate;
import org.hibernate.sql.ast.spi.query.predicate.ExistsPredicate;
import org.hibernate.sql.ast.spi.query.predicate.GroupedPredicate;
import org.hibernate.sql.ast.spi.query.predicate.InListPredicate;
import org.hibernate.sql.ast.spi.query.predicate.InSubQueryPredicate;
import org.hibernate.sql.ast.spi.query.predicate.Junction;
import org.hibernate.sql.ast.spi.query.predicate.LikePredicate;
import org.hibernate.sql.ast.spi.query.predicate.NegatedPredicate;
import org.hibernate.sql.ast.spi.query.predicate.NullnessPredicate;
import org.hibernate.sql.ast.spi.query.predicate.Predicate;
import org.hibernate.sql.ast.spi.query.predicate.PredicateCollector;
import org.hibernate.sql.ast.spi.query.predicate.SelfRenderingPredicate;
import org.hibernate.sql.ast.spi.query.predicate.ThruthnessPredicate;
import org.hibernate.sql.ast.spi.query.select.QueryGroup;
import org.hibernate.sql.ast.spi.query.select.QueryPart;
import org.hibernate.sql.ast.spi.query.select.QuerySpec;
import org.hibernate.sql.ast.spi.query.select.SelectClause;
import org.hibernate.sql.ast.spi.query.select.SelectStatement;
import org.hibernate.sql.ast.spi.query.select.SortSpecification;
import org.hibernate.sql.ast.spi.query.update.Assignable;
import org.hibernate.sql.ast.spi.query.update.Assignment;
import org.hibernate.sql.ast.spi.query.update.UpdateStatement;
import org.hibernate.sql.exec.internal.EntityKeyJdbcParameter;
import org.hibernate.sql.exec.internal.JdbcParameterImpl;
import org.hibernate.sql.exec.internal.JdbcParametersImpl;
import org.hibernate.sql.exec.internal.SqlTypedMappingJdbcParameter;
import org.hibernate.sql.exec.internal.VersionTypeSeedParameterSpecification;
import org.hibernate.sql.exec.spi.JdbcParameters;
import org.hibernate.sql.results.graph.DomainResult;
import org.hibernate.sql.results.graph.DomainResultCreationState;
import org.hibernate.sql.results.graph.EntityGraphTraversalState;
import org.hibernate.sql.results.graph.Fetch;
import org.hibernate.sql.results.graph.FetchParent;
import org.hibernate.sql.results.graph.Fetchable;
import org.hibernate.sql.results.graph.entity.EntityResultGraphNode;
import org.hibernate.sql.results.graph.instantiation.internal.DynamicInstantiation;
import org.hibernate.sql.results.graph.internal.ImmutableFetchList;
import org.hibernate.sql.results.internal.SqlSelectionImpl;
import org.hibernate.sql.results.internal.StandardEntityGraphTraversalStateImpl;
import org.hibernate.type.BasicPluralType;
import org.hibernate.type.BasicType;
import org.hibernate.type.BindableType;
import org.hibernate.type.BottomType;
import org.hibernate.type.JavaObjectType;
import org.hibernate.type.SqlTypes;
import org.hibernate.type.descriptor.converter.spi.BasicValueConverter;
import org.hibernate.type.descriptor.java.EnumJavaType;
import org.hibernate.type.descriptor.java.JavaType;
import org.hibernate.type.descriptor.java.JavaTypeHelper;
import org.hibernate.type.descriptor.jdbc.AggregateJdbcType;
import org.hibernate.type.descriptor.jdbc.ArrayJdbcType;
import org.hibernate.type.descriptor.jdbc.JdbcTypeIndicators;
import org.hibernate.type.descriptor.jdbc.internal.TemporalPreservationGuard;
import org.hibernate.type.internal.BasicTypeImpl;
import org.hibernate.type.spi.TypeConfiguration;
import org.hibernate.usertype.UserVersionType;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.ZonedDateTime;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

import static jakarta.persistence.metamodel.Type.PersistenceType.ENTITY;
import static java.lang.Boolean.TRUE;
import static java.util.Collections.emptyList;
import static java.util.Collections.emptyMap;
import static java.util.Collections.emptySet;
import static java.util.Collections.singleton;
import static java.util.Collections.singletonList;
import static org.hibernate.boot.model.process.internal.InferredBasicValueResolver.resolveSqlTypeIndicators;
import static org.hibernate.dialect.sql.ast.spi.SetOperationSupport.Capability.UNION_IN_SUBQUERY;
import static org.hibernate.dialect.sql.ast.spi.SubquerySupport.Feature.LATERAL;
import static org.hibernate.internal.util.NullnessHelper.coalesceSuppliedValues;
import static org.hibernate.internal.util.NullnessUtil.castNonNull;
import static org.hibernate.internal.util.StringHelper.unquote;
import static org.hibernate.metamodel.mapping.EntityDiscriminatorMapping.DISCRIMINATOR_ROLE_NAME;
import static org.hibernate.metamodel.mapping.internal.CurrentState.isFetchOmitted;
import static org.hibernate.metamodel.mapping.internal.MappingModelCreationHelper.buildColumnReferenceExpression;
import static org.hibernate.query.internal.QueryLogging.QUERY_MESSAGE_LOGGER;
import static org.hibernate.query.common.TemporalUnit.EPOCH;
import static org.hibernate.query.common.TemporalUnit.NANOSECOND;
import static org.hibernate.query.common.TemporalUnit.NATIVE;
import static org.hibernate.query.common.TemporalUnit.SECOND;
import static org.hibernate.query.sqm.BinaryArithmeticOperator.ADD;
import static org.hibernate.SPI.Role.IMPLEMENT;
import static org.hibernate.query.sqm.BinaryArithmeticOperator.MULTIPLY;
import static org.hibernate.query.sqm.BinaryArithmeticOperator.SUBTRACT;
import static org.hibernate.query.sqm.UnaryArithmeticOperator.UNARY_MINUS;
import static org.hibernate.query.sqm.internal.SqmMappingModelHelper.resolveExplicitTreatTarget;
import static org.hibernate.query.sqm.internal.SqmMappingModelHelper.resolveMappingModelExpressible;
import static org.hibernate.query.sqm.internal.SqmUtil.canUseForeignKey;
import static org.hibernate.query.sqm.internal.SqmUtil.hasRestrictedTarget;
import static org.hibernate.query.sqm.internal.SqmUtil.isFkOptimizationAllowed;
import static org.hibernate.query.sqm.sql.internal.CollectionFetchPaginationQueryTransformer.canNumberQueryRows;
import static org.hibernate.query.sqm.sql.spi.AggregateColumnAssignmentHandler.forEntityDescriptor;
import static org.hibernate.sql.ast.spi.query.SqlAstTreeHelper.hasFetchedPluralReachable;
import static org.hibernate.sql.ast.internal.TableGroupJoinHelper.determineJoinForPredicateApply;
import static org.hibernate.sql.ast.spi.query.SqlAstTreeHelper.combinePredicates;
import static org.hibernate.type.spi.TypeConfiguration.getSqlTemporalType;
import static org.hibernate.type.spi.TypeConfiguration.isDuration;
import static org.hibernate.usertype.internal.AbstractTimeZoneStorageCompositeUserType.ZONE_OFFSET_NAME;

/// Supported base for provider-defined SQM-to-SQL-AST translators.
///
/// Subclasses receive all translation input through [SqmTranslationRequest]
/// and should override only focused visitation behavior. A converter is
/// stateful, translates exactly one request, and must never be cached or shared.
/// Database-specific differences which can be expressed as a focused Dialect
/// capability should use that capability instead of a converter subclass.
///
/// @param <T> the produced SQL AST statement type
///
/// @author Steve Ebersole
@SPI(IMPLEMENT)
public abstract class BaseSqmToSqlAstConverter<T extends Statement> extends BaseSemanticQueryWalker
		implements SqmTranslator<T>, DomainResultCreationState, JdbcTypeIndicators {

//	private static final Logger LOG = Logger.getLogger( BaseSqmToSqlAstConverter.class );

	/// The alias of the path of a join which fetches a collection, when an entity
	/// graph or fetch profile fetches the collection, and there is no fetch join.
	private static final String COLLECTION_FETCH_ALIAS = "{fetch}";

	private final SqlAstCreationContext creationContext;
	private final boolean jpaQueryComplianceEnabled;
	private final SqmStatement<?> statement;

	private final QueryOptions queryOptions;
	private final LoadQueryInfluencers loadQueryInfluencers;
	private final SyntheticTableGroupSupport syntheticTableGroupSupport;

	private final Map<SqmParameter<?>, List<List<JdbcParameter>>> jdbcParamsBySqmParam = new IdentityHashMap<>();
	private final JdbcParameters jdbcParameters = new JdbcParametersImpl();
	private final SqmParameterMapping parameterMapping;
	private final QueryParameterBindings domainParameterBindings;
	private final Map<SqmParameter<?>, MappingModelExpressible<?>> sqmParameterMappingModelTypes = new LinkedHashMap<>();
	private final Map<JpaCriteriaParameter<?>, SqmJpaCriteriaParameterWrapper<?>> jpaCriteriaParamResolutions;
	private final List<DomainResult<?>> domainResults;
	private final EntityGraphTraversalState entityGraphTraversalState;

	private int fetchDepth;
	private int subqueryDepth;
	private String currentBagRole;
	private TableGroup currentBagTableGroup;
	private boolean resolvingCircularFetch;
	private boolean deduplicateSelectionItems;
	private ForeignKeyDescriptor.Nature currentlyResolvingForeignKeySide;
	private Map<NavigablePath, FetchOptions> fetchOptions;
	private SqmStatement<?> currentSqmStatement;
	private final Stack<SqmQueryPart<?>> sqmQueryPartStack = new StandardStack<>();
	private CteContainer cteContainer;
	/**
	 * A map from {@link SqmCteTable#getCteName()} to the final SQL name.
	 * We use this global map as most databases don't support shadowing of names.
	 */
	private Map<String, String> cteNameMapping;
	private boolean containsCollectionFetches;
	private boolean paginationInDerivedTable;
	private final Set<TableGroup> profileCollectionFetches = new HashSet<>();
	private final boolean preserveQueryRows;
	private final boolean rootIdentifiesQueryRows;
	/**
	 * Whether the rows of the query must be identified, so that the rows which
	 * fetched collections add to one of them are merged into one result, or null
	 * if not yet determined.
	 *
	 * @see #identifiesFetchedRows(SqmSelectStatement)
	 */
	private @Nullable Boolean identifyFetchedRows;
	/**
	 * Whether an entity graph or fetch profile fetches a collection which the
	 * query also joins, through a join of its own. Every row of the query then
	 * occurs once for each element of the collection.
	 */
	private boolean fetchesJoinedCollection;
	/// The implicit joins of collections. An implicit join is a join of the rows
	/// of a query, but it is not an element of the from clause of the query, and
	/// so only the translation of the query reveals that it multiplies the rows.
	///
	/// @see #implicitJoinsOfRows()
	private final List<PluralTableGroup> implicitCollectionJoins = new ArrayList<>();
	private boolean trackSelectionsForGroup;
	private SyntheticTableGroupDescriptor syntheticTableGroupDescriptor;

	// Captures the list of SqlSelection for a navigable path.
	// The map will only contain entries for order by elements of a QueryGroup, that refer to an attribute name
	// i.e. `(select e from Entity e union all ...) order by name` where `name` is an attribute of the type `Entity`
	private Map<NavigablePath, Map.Entry<Integer, List<SqlSelection>>> trackedFetchSelectionsForGroup = emptyMap();

	private List<Map.Entry<OrderByFragment, TableGroup>> orderByFragments;

	private final SqlAliasBaseManager sqlAliasBaseManager = new SqlAliasBaseManager();
	private final Stack<SqlAstProcessingState> processingStateStack = new StandardStack<>();
	private final Stack<FromClauseIndex> fromClauseIndexStack = new StandardStack<>();

	// Captures all entity name uses under which a table group is being used within the current conjunct.
	// Outside a top level conjunct, it represents the "global uses" i.e. select, from, group and order by clauses.
	// Top level conjunct contexts like visitWhereClause, visitHavingClause, visitOrPredicate and visitNestedTopLevelPredicate
	// stash away the parent entity name uses, consumes the entity name uses of the conjunct by rendering a type restriction,
	// and then restore the parent entity name uses again.
	private final Map<TableGroup, Map<String, EntityNameUse>> tableGroupEntityNameUses = new IdentityHashMap<>();

	private SqlAstProcessingState lastPoppedProcessingState;
	private FromClauseIndex lastPoppedFromClauseIndex;
	private SqmJoin<?, ?> currentlyProcessingJoin;
	protected Predicate additionalRestrictions;

	private final Stack<Clause> currentClauseStack = new StandardStack<>();
	private final Stack<Supplier<MappingModelExpressible<?>>> inferrableTypeAccessStack = new StandardStack<>();
	private final Stack<List<QueryTransformer>> queryTransformers = new StandardStack<>();
	private boolean inTypeInference;
	private boolean inImpliedResultTypeInference;
	private boolean inNestedContext;
	private Supplier<MappingModelExpressible<?>> functionImpliedResultTypeAccess;

	private SqmByUnit appliedByUnit;
	private Expression adjustedTimestamp;
	private SqmExpressible<?> adjustedTimestampType; //TODO: remove this once we can get a Type directly from adjustedTimestamp
	private Expression adjustmentScale;
	private boolean negativeAdjustment;

	private final Set<AssociationKey> visitedAssociationKeys = new HashSet<>();
	private final HashMap<MetadataKey<?, ?>, Object> metadata = new HashMap<>();
	private final MappingMetamodel domainModel;

	@SPI(IMPLEMENT)
	protected BaseSqmToSqlAstConverter(SqmTranslationRequest<?> request) {
		this.inferrableTypeAccessStack.push( () -> null );
		this.creationContext = request.creationContext();
		this.jpaQueryComplianceEnabled = creationContext.isJpaQueryComplianceEnabled();

		this.statement = request.statement();
		this.currentSqmStatement = statement;
		this.deduplicateSelectionItems = request.deduplicateSelectionItems();

		if ( statement instanceof SqmSelectStatement<?> selectStatement ) {
			preserveQueryRows = shouldPreserveQueryRows( selectStatement, request );
			// A root which occurs once already identifies its result, so the rows which
			// a collection of the root introduces are merged without numbering them. A
			// scrollable result has only the numbering to tell where a result ends.
			rootIdentifiesQueryRows = preserveQueryRows
					&& !request.queryOptions().isScrollExecution()
					&& selectStatement.producesOneResultPerRoot();
			// NOTE: note the difference here between `JpaSelection#getSelectionItems`
			//		and `SqmSelectClause#getSelections`.
			//
			//		- `#getSelectionItems` returns individual select-items.  "grouped" selections,
			//			such as dynamic-instantiation, unwrap themselves (possibly recursively).
			//			It is a JPA-defined method
			//
			//		- `#getSelections` returns top-level selections.  These are ultimately the
			//			domain-results of the query
			this.domainResults = new ArrayList<>(
					selectStatement.getQueryPart().getFirstQuerySpec()
							.getSelectClause()
							.getSelections()
							.size()
			);

			// We can't deduplicate select items with query groups,
			// otherwise a query might fail with inconsistent select items
			//
			// select e1.id, e1.id from Entity1 e1
			// union all
			// select e2.id, e2.parentId from Entity2 e2
			if ( selectStatement.getQueryPart() instanceof SqmQueryGroup<?> ) {
				this.deduplicateSelectionItems = false;
			}
			this.entityGraphTraversalState = entityGraphTraversalState( creationContext, request.queryOptions() );
		}
		else {
			this.domainResults = null;
			preserveQueryRows = false;
			rootIdentifiesQueryRows = false;
			this.entityGraphTraversalState = null;
		}

		this.queryOptions = request.queryOptions();
		this.loadQueryInfluencers = request.loadQueryInfluencers();
		this.syntheticTableGroupSupport = creationContext.getSessionFactory()
				.getJdbcServices()
				.getDialect()
				.getSyntheticTableGroupSupport();
		this.parameterMapping = request.parameterMapping();
		this.domainParameterBindings = request.parameterBindings();
		this.jpaCriteriaParamResolutions =
				parameterMapping.getParameterResolutions()
						.getJpaCriteriaParamResolutions();
		this.domainModel = creationContext.getMappingMetamodel();
	}

	private boolean shouldPreserveQueryRows(
			SqmSelectStatement<?> selectStatement, SqmTranslationRequest<?> request) {
		if ( !request.loadQueryInfluencers().hasEnabledFetchProfiles() ) {
			return false;
		}
		// Explicit collection fetches retain their existing result and pagination semantics.
		return !selectStatement.containsCollectionFetches()
				&& canNumberQueryRows( creationContext.getSessionFactory() )
				&& !returnsEntities(
						selectStatement,
						request.resultType(),
						request.queryOptions().getTupleTransformer(),
						creationContext.getMappingMetamodel()
				);
	}

	/**
	 * Whether the given query returns a list of entities, from which duplicate
	 * instances are removed, rather than arrays, tuples, or other objects.
	 */
	private static boolean returnsEntities(
			@Nonnull SqmSelectStatement<?> selectStatement,
			@Nullable Class<?> resultType,
			@Nullable TupleTransformer<?> tupleTransformer,
			@Nonnull MappingMetamodelImplementor metamodel) {
		final var selections = selectStatement.getQueryPart().getFirstQuerySpec().getSelectClause().getSelections();
		final var selectedType = selections.size() == 1
				? selections.get( 0 ).getSelectableNode().getJavaTypeIfKnown()
				: null;
		return selectedType != null && metamodel.findEntityDescriptor( selectedType ) != null
			&& tupleTransformer == null
			&& ( resultType == null || resultType == Object.class
					|| metamodel.findEntityDescriptor( resultType ) != null );
	}

	/**
	 * Whether the rows of the given query must be identified, so that the rows
	 * which fetched collections add to one row of the query are merged into one
	 * result. A fetch join never changes the number of results of a query, and
	 * unless the entities it selects identify its rows, only an identifier of the
	 * row tells which rows a fetch join added to it.
	 * <p>
	 * The rows are identified in one of two ways:
	 * <ul>
	 * <li>by the identifiers of the elements of the from clause which make up a
	 *     row, which the query then selects, or
	 * <li>by {@linkplain #numbersRowsInDerivedTable numbering them in a derived
	 *     table} which holds the query without its fetched collections, when the
	 *     query is paginated in the derived table, or when the identifiers don't
	 *     identify its rows.
	 * </ul>
	 * <p>
	 * A query which is paginated in a derived table by a database which cannot
	 * number its rows selects the identifiers in the derived table, in place of
	 * a row number.
	 * <p>
	 * The identifiers don't identify the rows of a query which:
	 * <ul>
	 * <li>has a root or join which is a subquery, a CTE, or a set-returning
	 *     function, and so has no identifier,
	 * <li>joins, without fetching it, a collection which has a collection table
	 *     with no key that identifies its rows, that is, a bag with neither a
	 *     collection id nor a unique key on its element, which may hold an
	 *     element more than once, or a collection whose index or element has a
	 *     column of a type which cannot be compared, or
	 * <li>groups its rows, or selects an aggregate or window function, whose
	 *     value the rows which a fetched collection adds would change.
	 * </ul>
	 * <p>
	 * A database which cannot number the rows of a query, since it has neither
	 * window functions nor a row number function, rejects such a query with a
	 * {@link QueryException}. A {@code distinct} query is never rejected, since
	 * its results are its distinct selections, which are found in memory, and
	 * so its rows are neither numbered nor identified. When it groups its rows,
	 * or selects an aggregate or window function, it is held in a derived table,
	 * without its fetched collections, which are joined outside.
	 *
	 * @see SqmQueryPart#mergesRepeatedEntities()
	 * @see ResultRowIdentifierQueryTransformer
	 */
	public static boolean identifiesFetchedRows(@Nonnull SqmSelectStatement<?> selectStatement) {
		final var queryPart = unwrapQueryPart( selectStatement.getQueryPart() );
		final var querySpec = queryPart.getFirstQuerySpec();
		return queryPart == querySpec
			&& !querySpec.selectsElementsAsRows()
			&& !querySpec.mergesRepeatedEntities();
	}

	private static SqmQueryPart<?> unwrapQueryPart(SqmQueryPart<?> queryPart) {
		while ( queryPart instanceof SqmQueryGroup<?> group && group.getQueryParts().size() == 1 ) {
			queryPart = group.getQueryParts().get( 0 );
		}
		return queryPart;
	}

	private boolean isWrappedResultQuerySpec(SqmQueryPart<?> queryPart) {
		return statement instanceof SqmSelectStatement<?> selectStatement
				&& !selectStatement.usesDistinct()
				&& unwrapQueryPart( selectStatement.getQueryPart() ) == queryPart;
	}

	/**
	 * Whether the rows of the given query, which {@linkplain #identifiesFetchedRows
	 * must be identified}, are numbered in a derived table which holds the query
	 * without its fetched collections, and which then also applies its pagination.
	 * Values computed from several rows, by an aggregate or window function, are
	 * computed in the derived table, so that the rows which fetched collections
	 * add do not change them. This requires a database which can number the rows
	 * of a query.
	 */
	public static boolean numbersRowsInDerivedTable(
			@Nonnull SqmSelectStatement<?> selectStatement,
			@Nonnull SessionFactoryImplementor factory) {
		// the results of a distinct query are its distinct selections, and not
		// its rows, so numbering the rows would paginate the wrong thing
		return !selectStatement.usesDistinct() && canNumberQueryRows( factory );
	}

	/**
	 * Whether the rows of the given query, which {@linkplain #identifiesFetchedRows
	 * must be identified}, may be paginated in a derived table which holds the
	 * query without its fetched collections. The rows of the derived table are
	 * either {@linkplain #numbersRowsInDerivedTable numbered}, or else the derived
	 * table holds the identifiers of the elements which make up each row. When
	 * those identifiers don't identify the rows, a database which cannot number
	 * them rejects the query, whether it is paginated or not.
	 */
	public static boolean paginatesRowsInDerivedTable(@Nonnull SqmSelectStatement<?> selectStatement) {
		// the results of a distinct query are its distinct selections, and not
		// its rows, so they are found, and then paginated, in memory
		return !selectStatement.usesDistinct();
	}

	/// Why the identifiers of the elements which make up a row of a query which
	/// fetches a collection don't identify the row, or `null` if they do.
	private static @Nullable String unidentifiedRowsReason(
			@Nullable ResultRowIdentifierQueryTransformer rowIdentifiers,
			boolean computesAcrossRows) {
		if ( rowIdentifiers == null ) {
			return "joins an element which is neither an entity nor an element of a collection";
		}
		else if ( rowIdentifiers.getUnidentifiedRowsReason() != null ) {
			return rowIdentifiers.getUnidentifiedRowsReason();
		}
		else if ( computesAcrossRows ) {
			// the rows which the fetch adds would be grouped or aggregated
			return "groups its rows, or computes an aggregate or window function";
		}
		else {
			return null;
		}
	}

	/**
	 * Whether the query fetches a collection, and its rows must be identified so
	 * that the rows which the fetch adds to one of them are merged into one result.
	 */
	private boolean identifiesFetchedRows() {
		if ( !containsCollectionFetches || !( statement instanceof SqmSelectStatement<?> selectStatement ) ) {
			return false;
		}
		if ( identifyFetchedRows == null ) {
			identifyFetchedRows = identifiesFetchedRows( selectStatement );
		}
		return identifyFetchedRows;
	}

	/// The implicit joins of collections which are joins of the rows of the query,
	/// when the query also fetches a collection, or else an empty list.
	///
	/// A collection is fetched by a join of its own, and never by an implicit
	/// join, which might not have every element of the collection. So the rows of
	/// the query must be identified, even when the query itself does not reveal
	/// that a join multiplies its rows. Then each row of the implicit join is a
	/// result, just as for an explicit join of the collection, and the rows which
	/// the fetch adds to it are merged into it. This is so whether the fetched
	/// collection is the implicitly joined collection, or any other collection.
	///
	/// The caller handles a `distinct` query separately: its results are its
	/// distinct selections, and so its rows are not identified.
	private List<PluralTableGroup> implicitJoinsOfRows() {
		if ( !containsCollectionFetches
				|| implicitCollectionJoins.isEmpty()
				|| !( statement instanceof SqmSelectStatement<?> selectStatement )
				|| !( unwrapQueryPart( selectStatement.getQueryPart() ) instanceof SqmQuerySpec<?> ) ) {
			return emptyList();
		}
		final var fromClauseIndex = getFromClauseIndex();
		final List<PluralTableGroup> implicitJoins = new ArrayList<>();
		for ( var implicitJoin : implicitCollectionJoins ) {
			final var path = implicitJoin.getNavigablePath();
			// an implicit join in a subquery is not a join of the rows of the query
			if ( fromClauseIndex.findTableGroupOnCurrentFromClause( path ) == implicitJoin ) {
				implicitJoins.add( implicitJoin );
			}
		}
		return implicitJoins;
	}

	private SessionFactoryImplementor getSessionFactory() {
		return loadQueryInfluencers.getSessionFactory();
	}

	private MappingMetamodelImplementor getMappingMetamodel() {
		return creationContext.getMappingMetamodel();
	}

	private SqmFunctionRegistry getSqmFunctionRegistry() {
		return creationContext.getSqmFunctionRegistry();
	}

	private JpaMetamodel getJpaMetamodel() {
		return creationContext.getJpaMetamodel();
	}

	private static EntityGraphTraversalState entityGraphTraversalState
			(SqlAstCreationContext creationContext, QueryOptions queryOptions) {
		final var appliedGraph = queryOptions.getAppliedGraph();
		if ( appliedGraph != null
				&& appliedGraph.getSemantic() != null
				&& appliedGraph.getGraph() != null ) {
			return new StandardEntityGraphTraversalStateImpl(
					appliedGraph.getSemantic(), appliedGraph.getGraph(),
					creationContext.getJpaMetamodel()
			);
		}
		else {
			return null;
		}
	}

	private static Boolean stackMatchHelper(SqlAstProcessingState processingState, SqlAstProcessingState state) {
		if ( !( processingState instanceof SqlAstQueryPartProcessingState sqlAstQueryPartProcessingState ) ) {
			return false;
		}
		else if ( processingState == state ) {
			return null;
		}
		else {
			final var part = sqlAstQueryPartProcessingState.getInflightQueryPart();
			return part instanceof QueryGroup group
				&& group.getQueryParts().isEmpty()
					? null
					: false;
		}
	}

	private static Boolean matchSqlAstWithQueryPart(SqlAstProcessingState state, QueryPart cteQueryPartLocal) {
		if ( state instanceof SqlAstQueryPartProcessingState sqlAstQueryPartProcessingState ) {
			if ( sqlAstQueryPartProcessingState.getInflightQueryPart() == cteQueryPartLocal ) {
				return true;
			}
		}
		return null;
	}

	public Map<SqmParameter<?>, MappingModelExpressible<?>> getSqmParameterMappingModelExpressibleResolutions() {
		return sqmParameterMappingModelTypes;
	}

	protected Stack<SqlAstProcessingState> getProcessingStateStack() {
		return processingStateStack;
	}

	protected void pushProcessingState(SqlAstProcessingState processingState) {
		pushProcessingState( processingState, new FromClauseIndex( getFromClauseIndex() ) );
	}

	protected void pushProcessingState(SqlAstProcessingState processingState, FromClauseIndex fromClauseIndex) {
		fromClauseIndexStack.push( fromClauseIndex );
		processingStateStack.push( processingState );
	}

	protected void popProcessingStateStack() {
		lastPoppedFromClauseIndex = fromClauseIndexStack.pop();
		lastPoppedProcessingState = processingStateStack.pop();
	}

	private SqlAstQueryNodeProcessingState currentQueryNodeProcessingState() {
		return (SqlAstQueryNodeProcessingState) getProcessingStateStack().getCurrent();
	}

	private QuerySpec currentQuerySpec() {
		return currentQueryPart().getLastQuerySpec();
	}

	private QueryPart currentQueryPart() {
		final var processingState =
				(SqlAstQueryPartProcessingState)
						getProcessingStateStack().getCurrent();
		return processingState.getInflightQueryPart();
	}

	private SqmAliasedNodeCollector currentSqlSelectionCollector() {
		return (SqmAliasedNodeCollector) getCurrentProcessingState().getSqlExpressionResolver();
	}

	protected SqmStatement<?> getStatement() {
		return statement;
	}

	@Override
	public Dialect getDialect() {
		return creationContext.getDialect();
	}

	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// SqlTypeDescriptorIndicators

	@Override
	@Nonnull
	public TypeConfiguration getTypeConfiguration() {
		return creationContext.getTypeConfiguration();
	}

	private SessionFactoryOptions getSessionFactoryOptions() {
		// TODO : FIX ME
		return getSessionFactory().getSessionFactoryOptions();
	}

	@Override
	public int getPreferredSqlTypeCodeForBoolean() {
		return getSessionFactoryOptions().getPreferredSqlTypeCodeForBoolean();
	}

	@Override
	public int getPreferredSqlTypeCodeForDuration() {
		return getSessionFactoryOptions().getPreferredSqlTypeCodeForDuration();
	}

	@Override
	public int getPreferredSqlTypeCodeForUuid() {
		return getSessionFactoryOptions().getPreferredSqlTypeCodeForUuid();
	}

	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// FromClauseAccess

	@Override
	public TableGroup findTableGroup(NavigablePath navigablePath) {
		return getFromClauseAccess().findTableGroup( navigablePath );
	}

	@Override
	public TableGroup findTableGroupOnCurrentFromClause(NavigablePath navigablePath) {
		return getFromClauseAccess().findTableGroupOnCurrentFromClause( navigablePath );
	}

	@Override
	public ModelPart resolveModelPart(NavigablePath navigablePath) {
		// again, assume that the path refers to a TableGroup
		return getFromClauseAccess().findTableGroup( navigablePath ).getModelPart();
	}

	@Override
	public void registerTableGroup(NavigablePath navigablePath, TableGroup tableGroup) {
		throw new UnsupportedOperationException();
	}

	@Override
	public @Nullable TableGroup findTableGroupByIdentificationVariable(String identificationVariable) {
		return getFromClauseAccess().findTableGroupByIdentificationVariable( identificationVariable );
	}

	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// SqlAstCreationState

	@Override
	public SqlAstCreationContext getCreationContext() {
		return creationContext;
	}

	@Override
	public SqlAstProcessingState getCurrentProcessingState() {
		return processingStateStack.getCurrent();
	}

	@Override
	public SqlExpressionResolver getSqlExpressionResolver() {
		return getCurrentProcessingState().getSqlExpressionResolver();
	}

	@Override
	public SqlAliasBaseGenerator getSqlAliasBaseGenerator() {
		return sqlAliasBaseManager;
	}

	@Override
	public void registerLockMode(String identificationVariable, LockMode explicitLockMode) {
		throw new UnsupportedOperationException( "Registering lock modes should only be done for result set mappings" );
	}

	public QueryOptions getQueryOptions() {
		return queryOptions;
	}

	public LoadQueryInfluencers getLoadQueryInfluencers() {
		return loadQueryInfluencers;
	}

	public FromClauseIndex getFromClauseIndex() {
		return (FromClauseIndex) getFromClauseAccess();
	}

	@Override
	public FromClauseAccess getFromClauseAccess() {
		final var fromClauseIndex = fromClauseIndexStack.getCurrent();
		return fromClauseIndex == null ? lastPoppedFromClauseIndex : fromClauseIndex;
	}

	@Override
	public Stack<Clause> getCurrentClauseStack() {
		return currentClauseStack;
	}

	@Override
	public Stack<SqmQueryPart<?>> getSqmQueryPartStack() {
		return sqmQueryPartStack;
	}

	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Statements

	@Override
	public SqmTranslation<T> translate() {
		final var sqmStatement = getStatement();
		//noinspection unchecked
		final T statement = (T) visitWithRequiredResult( sqmStatement );
		pruneTableGroupJoins();
		final var pagination = pagination();
		if ( pagination == SqmPagination.MEMORY ) {
			// Only the query plan may apply this page. In particular, a declined
			// rewrite must not leave a limit on the rows of the collection joins.
			final var queryPart = ((SelectStatement) statement).getQueryPart();
			queryPart.setOffsetClauseExpression( null );
			queryPart.setFetchClauseExpression( null, FetchClauseType.ROWS_ONLY );
		}
		return new StandardSqmTranslation<>(
				statement,
				getJdbcParamsBySqmParam(),
				sqmParameterMappingModelTypes,
				lastPoppedProcessingState.getSqlExpressionResolver(),
				getFromClauseAccess(),
				pagination
		);
	}

	private SqmPagination pagination() {
		if ( !( statement instanceof SqmSelectStatement<?> select )
				|| queryOptions.peekOriginalLimit().isEmpty()
						&& select.getOffset() == null && select.getFetch() == null ) {
			return SqmPagination.NONE;
		}
		else if ( paginationInDerivedTable ) {
			return SqmPagination.DERIVED_TABLE;
		}
		else if ( containsCollectionFetches || queryOptions.isLimitInMemoryEnabled() == TRUE ) {
			return SqmPagination.MEMORY;
		}
		else {
			return SqmPagination.QUERY;
		}
	}


	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Update statement

	@Override
	public UpdateStatement visitUpdateStatement(SqmUpdateStatement<?> sqmStatement) {
		final var oldCteContainer = this.cteContainer;
		final var cteContainer = visitCteContainer( sqmStatement );
		final var oldSqmStatement = this.currentSqmStatement;

		this.currentSqmStatement = sqmStatement;
		final var sqmTarget = sqmStatement.getTarget();
		final String entityName = sqmTarget.getEntityName();

		final var entityDescriptor =
				getCreationContext().getMappingMetamodel()
						.getEntityDescriptor( entityName );
		assert entityDescriptor != null;

		final var fromClause = new FromClause( 1 );
		final var queryNodeProcessingState = new SqlAstQueryNodeProcessingStateImpl(
				fromClause,
				getCurrentProcessingState(),
				this,
				getCurrentClauseStack()::getCurrent
		);
		pushProcessingState( queryNodeProcessingState );

		try {
			consumeFromClauseRoot( sqmTarget );
			final var rootTableGroup = getFromClauseAccess().getTableGroup( sqmTarget.getNavigablePath() );

			final var assignments = visitSetClause( sqmStatement.getSetClause() );
			final boolean increment = entityDescriptor.isVersioned()
					&& entityDescriptor.getMutationQuerySupport() != null
					&& SqmMutationStrategyHelper.requiresVersionIncrement(
							sqmStatement,
							entityDescriptor,
							SqmMutationStrategyHelper.assignedAttributes( sqmStatement, entityDescriptor )
					);
			addVersionedAssignment( assignments::add, sqmStatement, increment );

			Predicate suppliedPredicate = null;
			final var whereClause = sqmStatement.getWhereClause();
			if ( whereClause != null ) {
				suppliedPredicate = visitWhereClause( whereClause.getPredicate() );
			}

			return new UpdateStatement(
					cteContainer,
					(NamedTableReference) rootTableGroup.getPrimaryTableReference(),
					entityDescriptor,
					fromClause,
					assignments,
					combinePredicates( suppliedPredicate,
							combinePredicates( queryNodeProcessingState.getPredicate(),
									additionalRestrictions ) ),
					emptyList()
			);
		}
		finally {
			popProcessingStateStack();
			this.currentSqmStatement = oldSqmStatement;
			this.cteContainer = oldCteContainer;
		}
	}

	public void addVersionedAssignment(Consumer<Assignment> assignmentConsumer, SqmUpdateStatement<?> sqmStatement) {
		addVersionedAssignment( assignmentConsumer, sqmStatement, false );
	}

	public void addVersionedAssignment(
			Consumer<Assignment> assignmentConsumer,
			SqmUpdateStatement<?> sqmStatement,
			boolean requireVersionIncrement) {
		if ( sqmStatement.isVersioned() || requireVersionIncrement ) {
			final var persister =
					getMappingMetamodel()
							.findEntityDescriptor( sqmStatement.getTarget().getEntityName() );
			if ( !persister.isVersioned() ) {
				throw new SemanticException( "Increment option specified for update of non-versioned entity", (String) null );
			}

			final var versionType = persister.getVersionType();
			if ( versionType instanceof UserVersionType ) {
				throw new SemanticException( "User-defined version types not supported for increment option", (String) null );
			}

			final var versionMapping = persister.getVersionMapping();
			final var versionPath = (SqmBasicValuedSimplePath<?>)
					SqmExpressionHelper.get( sqmStatement.getRoot(), versionMapping.getPartName() );
			final ColumnReference versionColumn;
			currentClauseStack.push( Clause.SET );
			try {
				// Visit the path like an explicit assignment so we retain the join to the table declaring the version.
				versionColumn = visitBasicValuedPath( versionPath ).getColumnReference();
			}
			finally {
				currentClauseStack.pop();
			}
			assert versionColumn != null;
			final var value =
					versionMapping.getJdbcMapping().getJdbcType().isTemporal()
							? new VersionTypeSeedParameterSpecification( versionMapping )
							: versionIncrementExpression( persister, versionColumn, versionMapping, versionType );
			assignmentConsumer.accept( new Assignment( versionColumn, value ) );
		}
	}

	private static Expression versionIncrementExpression(
			EntityPersister persister,
			ColumnReference versionColumn,
			EntityVersionMapping versionMapping,
			BasicType<?> versionType) {
		final var versionJavaType = persister.getVersionJavaType();
		final Integer temporalPrecision = versionMapping.getTemporalPrecision();
		final Integer precision =
				temporalPrecision != null
						? temporalPrecision
						: versionMapping.getPrecision();
		final Integer scale = versionMapping.getScale();
		final Long length = versionMapping.getLength();
		return new BinaryArithmeticExpression(
				versionColumn,
				ADD,
				new QueryLiteral<>(
						versionJavaType.next(
								versionJavaType.seed(
										length,
										precision,
										scale,
										persister.getFactory().getWrapperOptions()
								),
								length,
								precision,
								scale,
								persister.getFactory().getWrapperOptions()
						),
						versionType
				),
				versionType
		);
	}

	@Override
	public List<Assignment> visitSetClause(SqmSetClause setClause) {
		final ArrayList<Assignment> assignments = new ArrayList<>( setClause.getAssignments().size() );

		final var target = ( (SqmDmlStatement<?>) currentSqmStatement ).getTarget();
		final String entityName = target.getEntityName();
		final var entityDescriptor =
				getCreationContext().getMappingMetamodel()
						.getEntityDescriptor( entityName );

		// Returns a new instance for collecting assignments if needed
		final var aggregateColumnAssignmentHandler =
				forEntityDescriptor( entityDescriptor, setClause.getAssignments().size() );

		for ( var sqmAssignment : setClause.getAssignments() ) {
			final PathInterpretation<?> assignedPathInterpretation;
			try {
				currentClauseStack.push( Clause.SET );
				assignedPathInterpretation =
						(PathInterpretation<?>)
								visitWithRequiredResult( sqmAssignment.getTargetPath() );
				ForeignKeyAssignment.verifyAssignable( sqmAssignment.getTargetPath(),
						assignedPathInterpretation.getExpressionType(), getFromClauseIndex() );
			}
			finally {
				currentClauseStack.pop();
			}

			try {
				inferrableTypeAccessStack.push( assignedPathInterpretation::getExpressionType );
				currentClauseStack.push( Clause.SET_EXPRESSION );

				final var assignmentValue = sqmAssignment.getValue();
				final var assignmentValueParameter = getSqmParameter( assignmentValue );
				final var pathSqlExpression = assignedPathInterpretation.getSqlExpression();
				final var targetColumnReferences =
						pathSqlExpression instanceof SqlTupleContainer sqlTupleContainer
								? sqlTupleContainer.getSqlTuple().getColumnReferences()
								: pathSqlExpression.getColumnReference().getColumnReferences();
				if ( assignmentValueParameter != null ) {
					final ArrayList<Expression> expressions = new ArrayList<>( targetColumnReferences.size() );
					consumeSqmParameter(
							assignmentValueParameter,
							assignedPathInterpretation.getExpressionType(),
							(index, jdbcParameter) -> expressions.add( jdbcParameter )
					);
					if ( pathSqlExpression instanceof SqlTupleContainer ) {
						addAssignment(
								assignments,
								aggregateColumnAssignmentHandler,
								(Assignable) assignedPathInterpretation,
								targetColumnReferences,
								new SqlTuple( expressions, assignedPathInterpretation.getExpressionType() )
						);
					}
					else {
						assert expressions.size() == 1;
						addAssignment(
								assignments,
								aggregateColumnAssignmentHandler,
								(Assignable) assignedPathInterpretation,
								targetColumnReferences,
								expressions.get( 0 )
						);
					}
				}
				else if ( pathSqlExpression instanceof SqlTupleContainer
						&& assignmentValue instanceof SqmLiteralNull<?> ) {
					final ArrayList<Expression> expressions = new ArrayList<>( targetColumnReferences.size() );
					for ( var targetColumnReference : targetColumnReferences ) {
						expressions.add( new QueryLiteral<>( null,
								(SqlExpressible) targetColumnReference.getExpressionType() ) );
					}
					addAssignment(
							assignments,
							aggregateColumnAssignmentHandler,
							(Assignable) assignedPathInterpretation,
							targetColumnReferences,
							new SqlTuple( expressions, assignedPathInterpretation.getExpressionType() )
					);
				}
				else {
					addAssignments(
							(Expression) visitWithRequiredResult( assignmentValue ),
							assignedPathInterpretation,
							targetColumnReferences,
							assignments,
							aggregateColumnAssignmentHandler
					);
				}
			}
			finally {
				currentClauseStack.pop();
				inferrableTypeAccessStack.pop();
			}
		}

		if ( aggregateColumnAssignmentHandler != null ) {
			aggregateColumnAssignmentHandler.aggregateAssignments( assignments );
		}

		return assignments;
	}

	private void addAssignments(
			Expression valueExpression,
			PathInterpretation<?> assignedPathInterpretation,
			List<ColumnReference> targetColumnReferences,
			ArrayList<Assignment> assignments,
			AggregateColumnAssignmentHandler aggregateColumnAssignmentHandler) {
		checkAssignment( valueExpression, assignedPathInterpretation.getExpressionType() );
		addAssignment(
				assignments,
				aggregateColumnAssignmentHandler,
				(Assignable) assignedPathInterpretation,
				targetColumnReferences,
				valueExpression
		);
	}

	private void checkAssignment(Expression valueExpression, ModelPart assignedPathType) {
		final int valueExprJdbcCount = getKeyExpressible( valueExpression.getExpressionType() ).getJdbcTypeCount();
		final int assignedPathJdbcCount = getKeyExpressible( assignedPathType ).getJdbcTypeCount();
		// TODO: why is this not an AssertionFailure instead of a DEBUG level log?!
		if ( valueExprJdbcCount != assignedPathJdbcCount ) {
			SqlTreeCreationLogger.LOGGER.debug(
					"JDBC type count does not match in UPDATE assignment between the assigned-path and the assigned-value; " +
							"this will likely lead to problems executing the query"
			);
		}
		assert assignedPathJdbcCount == valueExprJdbcCount;
	}

	private void addAssignment(
			List<Assignment> assignments,
			AggregateColumnAssignmentHandler aggregateColumnAssignmentHandler,
			Assignable assignable,
			List<ColumnReference> targetColumnReferences,
			Expression valueExpression) {
		if ( aggregateColumnAssignmentHandler != null ) {
			for ( var targetColumnReference : targetColumnReferences ) {
				aggregateColumnAssignmentHandler.addAssignment( assignments.size(), targetColumnReference );
			}
		}
		assignments.add( new Assignment( assignable, valueExpression ) );
	}

	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Delete statement

	@Override
	public DeleteStatement visitDeleteStatement(SqmDeleteStatement<?> statement) {
		final var oldCteContainer = cteContainer;
		final var cteContainer = this.visitCteContainer( statement );
		final var oldSqmStatement = this.currentSqmStatement;

		this.currentSqmStatement = statement;
		final var sqmTarget = statement.getTarget();
		final String entityName = sqmTarget.getEntityName();
		final var entityDescriptor =
				getMappingMetamodel()
						.getEntityDescriptor( entityName );
		assert entityDescriptor != null;

		final var fromClause = new FromClause( 1 );
		final var queryNodeProcessingState = new SqlAstQueryNodeProcessingStateImpl(
				fromClause,
				getCurrentProcessingState(),
				this,
				getCurrentClauseStack()::getCurrent
		);
		pushProcessingState( queryNodeProcessingState );

		try {
			consumeFromClauseRoot( sqmTarget );
			final var rootTableGroup = getFromClauseAccess().getTableGroup( sqmTarget.getNavigablePath() );

			Predicate suppliedPredicate = null;
			final var whereClause = statement.getWhereClause();
			if ( whereClause != null ) {
				suppliedPredicate = visitWhereClause( whereClause.getPredicate() );
			}

			return new DeleteStatement(
					cteContainer,
					(NamedTableReference) rootTableGroup.getPrimaryTableReference(),
					entityDescriptor,
					fromClause,
					combinePredicates(
							suppliedPredicate,
							combinePredicates(
									queryNodeProcessingState.getPredicate(),
									additionalRestrictions
							)
					),
					emptyList()
			);
		}
		finally {
			popProcessingStateStack();
			this.currentSqmStatement = oldSqmStatement;
			this.cteContainer = oldCteContainer;
		}
	}

	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Insert-select statement

	@Override
	public InsertStatement visitInsertSelectStatement(SqmInsertSelectStatement<?> sqmStatement) {
		final var oldCteContainer = cteContainer;
		final var cteContainer = this.visitCteContainer( sqmStatement );
		final var oldSqmStatement = this.currentSqmStatement;

		this.currentSqmStatement = sqmStatement;
		final String entityName = sqmStatement.getTarget().getEntityName();
		final var entityDescriptor =
				getMappingMetamodel()
						.getEntityDescriptor( entityName );
		assert entityDescriptor != null;

		final var selectQueryPart = sqmStatement.getSelectQueryPart();
		pushProcessingState(
				new SqlAstProcessingStateImpl(
						null,
						this,
						r -> new SqmAliasedNodePositionTracker(
								r,
								selectQueryPart.getFirstQuerySpec()
						)
				)
		);
		final InsertSelectStatement insertStatement;
		final AdditionalInsertValues additionalInsertValues;
		try {
			final var rootPath = sqmStatement.getTarget().getNavigablePath();
			final var rootTableGroup = entityDescriptor.createRootTableGroup(
					true,
					rootPath,
					sqmStatement.getTarget().getExplicitAlias(),
					null,
					() -> predicate -> additionalRestrictions = combinePredicates( additionalRestrictions, predicate ),
					this
			);

			getFromClauseAccess().registerTableGroup( rootPath, rootTableGroup );

			insertStatement = new InsertSelectStatement(
					cteContainer,
					(NamedTableReference) rootTableGroup.getPrimaryTableReference(),
					entityDescriptor,
					emptyList()
			);
			additionalInsertValues = visitInsertionTargetPaths(
					(assigable, references) -> insertStatement.addTargetColumnReferences( references ),
					sqmStatement,
					entityDescriptor,
					rootTableGroup
			);

			if ( hasJoins( rootTableGroup ) ) {
				throw new SemanticException( "Not expecting multiple table references for an SQM INSERT-SELECT", (String) null );
			}
		}
		finally {
			popProcessingStateStack();
		}

		insertStatement.setSourceSelectStatement(
				visitQueryPart( selectQueryPart )
		);

		insertStatement.getSourceSelectStatement().visitQuerySpecs(
				querySpec -> additionalInsertValues.applySelections( querySpec, getSessionFactory() )
		);
		if ( additionalInsertValues.requiresRowNumberIntermediate() ) {
			assert PooledSequenceInsert.canUseWindow( entityDescriptor, sqmStatement );
			PooledSequenceInsert.applyWindow(
					insertStatement,
					entityDescriptor,
					sqmStatement.getTarget().getNavigablePath()
			);
		}

		insertStatement.setConflictClause( visitConflictClause( sqmStatement.getConflictClause() ) );

		this.currentSqmStatement = oldSqmStatement;
		this.cteContainer = oldCteContainer;

		return insertStatement;
	}

	private static boolean hasJoins(TableGroup rootTableGroup) {
		return !rootTableGroup.getTableReferenceJoins().isEmpty()
			|| hasJoins( rootTableGroup.getTableGroupJoins() )
			|| hasJoins( rootTableGroup.getNestedTableGroupJoins() );
	}

	private static boolean hasJoins(List<TableGroupJoin> tableGroupJoins) {
		for ( var tableGroupJoin : tableGroupJoins ) {
			final var joinedGroup = tableGroupJoin.getJoinedGroup();
			if ( joinedGroup.isInitialized() ) {
				if ( joinedGroup.isVirtual() ) {
					return hasJoins( joinedGroup );
				}
				else {
					return true;
				}
			}
		}
		return false;
	}

	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Insert-values statement

	@Override
	public InsertStatement visitInsertValuesStatement(SqmInsertValuesStatement<?> sqmStatement) {
		final var oldCteContainer = this.cteContainer;
		final var cteContainer = this.visitCteContainer( sqmStatement );
		final var oldSqmStatement = this.currentSqmStatement;

		this.currentSqmStatement = sqmStatement;
		final String entityName = sqmStatement.getTarget().getEntityName();
		final var entityDescriptor =
				getMappingMetamodel()
						.getEntityDescriptor( entityName );
		assert entityDescriptor != null;

		pushProcessingState(
				new SqlAstProcessingStateImpl(
						null,
						this
				)
		);

		try {
			final var rootPath = sqmStatement.getTarget().getNavigablePath();
			final var rootTableGroup = entityDescriptor.createRootTableGroup(
					true,
					rootPath,
					sqmStatement.getTarget().getExplicitAlias(),
					null,
					() -> predicate -> additionalRestrictions = combinePredicates( additionalRestrictions, predicate ),
					this
			);

			getFromClauseAccess().registerTableGroup( rootPath, rootTableGroup );

			final var insertStatement = new InsertSelectStatement(
					cteContainer,
					(NamedTableReference) rootTableGroup.getPrimaryTableReference(),
					entityDescriptor,
					emptyList()
			);

			final var additionalInsertValues = visitInsertionTargetPaths(
					(assigable, references) -> insertStatement.addTargetColumnReferences( references ),
					sqmStatement,
					entityDescriptor,
					rootTableGroup
			);

			if ( hasJoins( rootTableGroup ) ) {
				throw new HibernateException( "Not expecting multiple table references for an SQM INSERT-SELECT" );
			}

			for ( var sqmValues : sqmStatement.getValuesList() ) {
				final var values = visitValues( sqmValues );
				additionalInsertValues.applyValues( values );
				insertStatement.getValuesList().add( values );
			}

			insertStatement.setConflictClause( visitConflictClause( sqmStatement.getConflictClause() ) );

			return insertStatement;
		}
		finally {
			popProcessingStateStack();
			this.currentSqmStatement = oldSqmStatement;
			this.cteContainer = oldCteContainer;
		}
	}

	@Override
	public ConflictClause visitConflictClause(SqmConflictClause<?> sqmConflictClause) {
		if ( sqmConflictClause == null ) {
			return null;
		}
		final var constraintAttributes = sqmConflictClause.getConstraintPaths();
		final List<String> constraintColumnNames = new ArrayList<>( constraintAttributes.size() );
		for ( var constraintAttribute : constraintAttributes ) {
			final var assignable = ( (Assignable) visitWithRequiredResult( constraintAttribute ) );
			for ( var columnReference : assignable.getColumnReferences() ) {
				constraintColumnNames.add( columnReference.getSelectableName() );
			}
		}
		final var updateAction = sqmConflictClause.getConflictAction();
		final List<Assignment> assignments;
		final Predicate predicate;
		if ( updateAction == null ) {
			assignments = emptyList();
			predicate = null;
		}
		else {
			final var excludedRoot = sqmConflictClause.getExcludedRoot();
			final var entityDescriptor = resolveEntityPersister( excludedRoot.getModel() );
			final var tableGroup = entityDescriptor.createRootTableGroup(
					true,
					excludedRoot.getNavigablePath(),
					excludedRoot.getExplicitAlias(),
					new SqlAliasBaseConstant( "excluded" ),
					() -> null,
					this
			);
			registerSqmFromTableGroup( excludedRoot, tableGroup );
			assignments = visitSetClause( updateAction.getSetClause() );
			final var whereClause = updateAction.getWhereClause();
			predicate = whereClause == null ? null : visitWhereClause( whereClause.getPredicate() );
		}

		return new ConflictClause( sqmConflictClause.getConstraintName(), constraintColumnNames, assignments, predicate );
	}

	@Internal
	public AdditionalInsertValues visitInsertionTargetPaths(
			BiConsumer<Assignable, List<ColumnReference>> targetColumnReferenceConsumer,
			SqmInsertStatement<?> sqmStatement,
			EntityPersister entityDescriptor, TableGroup rootTableGroup) {
		final var targetPaths = sqmStatement.getInsertionTargetPaths();
		final var discriminatorMapping = entityDescriptor.getDiscriminatorMapping();
		Expression versionExpression = null;
		Expression discriminatorExpression = null;
		BasicEntityIdentifierMapping identifierMapping = null;
		// We use the id property name to null the identifier generator variable if the target paths contain the id
		Generator identifierGenerator = entityDescriptor.getGenerator();
		final String identifierPropertyName =
				identifierGenerator != null
						? entityDescriptor.getIdentifierPropertyName()
						: null;
		final String versionAttributeName;
		boolean needsVersionInsert;
		if ( entityDescriptor.isVersioned() ) {
			versionAttributeName = entityDescriptor.getVersionMapping().getVersionAttribute().getAttributeName();
			needsVersionInsert = true;
		}
		else {
			versionAttributeName = null;
			needsVersionInsert = false;
		}
		currentClauseStack.push( Clause.INSERT );
		try {
			// Go through all target paths and remember if the target paths contain the version or id attributes
			for ( int i = 0; i < targetPaths.size(); i++ ) {
				final var path = targetPaths.get( i );
				final String localName = path.getNavigablePath().getLocalName();
				if ( localName.equals( identifierPropertyName ) ) {
					identifierGenerator = null;
				}
				else if ( localName.equals( versionAttributeName ) ) {
					needsVersionInsert = false;
				}
				final var assignable = (Assignable) visitWithRequiredResult( path );
				targetColumnReferenceConsumer.accept( assignable, assignable.getColumnReferences() );
			}
		}
		finally {
			currentClauseStack.pop();
		}
		if ( needsVersionInsert ) {
			final var versionPath = BasicValuedPathInterpretation.from(
					(SqmBasicValuedSimplePath<?>)
							SqmExpressionHelper.get( sqmStatement.getTarget(), versionAttributeName ),
					this,
					jpaQueryComplianceEnabled
			);
			final var targetColumnReferences = versionPath.getColumnReferences();
			assert targetColumnReferences.size() == 1;

			targetColumnReferenceConsumer.accept( versionPath, targetColumnReferences );
			versionExpression = new VersionTypeSeedParameterSpecification( entityDescriptor.getVersionMapping() );
		}
		if ( discriminatorMapping != null && discriminatorMapping.hasPhysicalColumn() ) {
			final var discriminatorPath = new BasicValuedPathInterpretation<>(
					new ColumnReference(
							rootTableGroup.resolveTableReference( discriminatorMapping.getContainingTableExpression() ),
							discriminatorMapping
					),
					rootTableGroup.getNavigablePath().append( discriminatorMapping.getPartName() ),
					discriminatorMapping,
					rootTableGroup
			);
			targetColumnReferenceConsumer.accept( discriminatorPath, discriminatorPath.getColumnReferences() );
			discriminatorExpression = new QueryLiteral<>(
					DiscriminatorHelper.toRelationalValue( entityDescriptor.getDiscriminatorValue() ),
					discriminatorMapping
			);

		}
		// This uses identity generation, so we don't need to list the column
		if ( identifierGenerator != null && identifierGenerator.generatedOnExecution()
				|| identifierGenerator instanceof CompositeNestedGeneratedValueGenerator ) {
			identifierGenerator = null;
		}
		else if ( identifierGenerator != null ) {
			// When we have an identifier generator, we somehow must list the identifier column in the insert statement.
			final boolean addIdColumn;
			if ( sqmStatement instanceof SqmInsertValuesStatement<?> ) {
				// For an InsertValuesStatement, we can just list the column, as we can inject a parameter in the VALUES clause.
				addIdColumn = true;
			}
			else if ( !( identifierGenerator instanceof BulkInsertionCapableIdentifierGenerator bulkInsertionCapableGenerator ) ) {
				// For non-identity generators that don't implement BulkInsertionCapableIdentifierGenerator, there is nothing we can do
				addIdColumn = false;
			}
			else {
				// Same condition as in AdditionalInsertValues#applySelections
				final Optimizer optimizer;
				if ( identifierGenerator instanceof OptimizableGenerator optimizableGenerator
						&& ( optimizer = optimizableGenerator.getOptimizer() ) != null
						&& optimizer.getIncrementSize() > 1
							|| !bulkInsertionCapableGenerator.supportsBulkInsertionIdentifierGeneration() ) {
					// If the dialect does not support window functions, we don't need the id column in the temporary table insert
					// because we will make use of the special "rn_" column that is auto-incremented and serves as temporary identifier for a row,
					// which is needed to control the generation of proper identifier values with the generator afterward
					addIdColumn = getDialect().getWindowFunctionSupport()
							.supports( WindowFunctionSupport.Feature.WINDOW_FUNCTIONS );
				}
				else {
					// If the generator supports bulk insertion and the optimizer uses an increment size of 1,
					// we can list the column, because we can emit a SQL expression.
					addIdColumn = true;
				}
			}
			identifierMapping = (BasicEntityIdentifierMapping) entityDescriptor.getIdentifierMapping();
			if ( addIdColumn ) {
				final var identifierPath = new BasicValuedPathInterpretation<>(
						new ColumnReference(
								rootTableGroup.resolveTableReference( identifierMapping.getContainingTableExpression() ),
								identifierMapping
						),
						rootTableGroup.getNavigablePath().append( identifierMapping.getPartName() ),
						identifierMapping,
						rootTableGroup
				);
				targetColumnReferenceConsumer.accept( identifierPath, identifierPath.getColumnReferences() );
			}
		}

		return new AdditionalInsertValues(
				versionExpression,
				discriminatorExpression,
				identifierGenerator,
				identifierMapping
		);
	}

	@Override
	public Values visitValues(SqmValues sqmValues) {
		final var insertionTargetPaths =
				currentSqmStatement instanceof SqmInsertStatement<?> insertStatement
						? insertStatement.getInsertionTargetPaths()
						: null;
		final var expressions = sqmValues.getExpressions();
		final ArrayList<Expression> valuesExpressions = new ArrayList<>( expressions.size() );
		for ( int i = 0; i < expressions.size(); i++ ) {
			// todo: add WriteExpression handling
			final var sqmExpression = expressions.get( i );
			valuesExpressions.add(
					insertionTargetPaths == null
							? (Expression) visitWithRequiredResult( sqmExpression )
							: visitWithInferredType( sqmExpression, insertionTargetPaths.get( i ) )
			);
		}
		return new Values( valuesExpressions );
	}

	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Select statement

	@Override
	public SelectStatement visitSelectStatement(SqmSelectStatement<?> statement) {
		final var oldCteContainer = cteContainer;
		final var newCteContainer = visitCteContainer( statement ); // sets the current cteContainer
		final var oldSqmStatement = currentSqmStatement;
		currentSqmStatement = statement;
		final var sqmQueryPart = statement.getQueryPart();
		final var queryPart = transformCollectionFetches( sqmQueryPart, visitQueryPart( sqmQueryPart ) );
		try {
			return new SelectStatement( newCteContainer, queryPart,
					queryPart.isRoot() ? domainResults : emptyList() );
		}
		finally {
			currentSqmStatement = oldSqmStatement;
			cteContainer = oldCteContainer;
			rootPathsForLockingCollector = null;
		}
	}

	@Override
	@Internal
	public DynamicInstantiation<?> visitDynamicInstantiation(SqmDynamicInstantiation<?> sqmDynamicInstantiation) {
		final var instantiationTarget = sqmDynamicInstantiation.getInstantiationTarget();
		final var dynamicInstantiation =
				new DynamicInstantiation<>( instantiationTarget.getNature(),
						interpretInstantiationTarget( instantiationTarget ) );
		for ( var sqmArgument : sqmDynamicInstantiation.getArguments() ) {
			if ( sqmArgument.getSelectableNode() instanceof SqmPath<?> sqmPath ) {
				prepareForSelection( sqmPath );
			}
			dynamicInstantiation.addArgument( sqmArgument.getAlias(),
					(DomainResultProducer<?>) visitWithRequiredResult( sqmArgument ) );
		}
		dynamicInstantiation.complete();
		return dynamicInstantiation;
	}

	private JavaType<?> interpretInstantiationTarget(SqmDynamicInstantiationTarget<?> instantiationTarget) {
		return getCreationContext().getTypeConfiguration().getJavaTypeRegistry()
				.resolveDescriptor( switch ( instantiationTarget.getNature() ) {
					case LIST -> List.class;
					case MAP -> Map.class;
					default -> instantiationTarget.getJavaType();
				} );
	}

	@Override
	public CteStatement visitCteStatement(SqmCteStatement<?> sqmCteStatement) {
		final var sqmCteTable = sqmCteStatement.getCteTable();
		final String cteName = getCteName( sqmCteTable );
		final var selectStatement = sqmCteStatement.getCteDefinition();
		final var queryPart = selectStatement.getQueryPart();
		final var cycleLiteral = getLiteral( sqmCteStatement.getCycleLiteral() );
		final var noCycleLiteral = getLiteral( sqmCteStatement.getNoCycleLiteral() );
		final var cycleMarkType = cycleLiteral == null ? null : cycleLiteral.getJdbcMapping();
		final var stringType =
				getTypeConfiguration()
						.getBasicTypeForJavaType( String.class );
		if ( queryPart instanceof SqmQueryGroup<?> queryGroup
				&& queryPart.getSortSpecifications().isEmpty()
				&& queryPart.getFetchExpression() == null
				&& queryPart.getOffsetExpression() == null ) {
			switch ( queryGroup.getSetOperator() ) {
				case UNION:
				case UNION_ALL:
					if ( queryGroup.getQueryParts().size() == 2 ) {
						// This could potentially be a recursive CTE,
						// for which we need to visit the non-recursive part first
						// and register a CteStatement before visiting the recursive part.
						// This is important, because the recursive part will refer to the CteStatement,
						// hence we require that it is registered already
						final var oldCteContainer = cteContainer;
						final var subCteContainer = visitCteContainer( selectStatement );
						// Note that the following is a trimmed down version of what visitQueryGroup does
						try {
							final var firstPart = queryGroup.getQueryParts().get( 0 );
							final var secondPart = queryGroup.getQueryParts().get( 1 );
							final List<QueryPart> newQueryParts = new ArrayList<>( 2 );
							final var group = new QueryGroup(
									getProcessingStateStack().isEmpty(),
									queryGroup.getSetOperator(),
									newQueryParts
							);

							final var processingState = new SqlAstQueryPartProcessingStateImpl(
									group,
									getCurrentProcessingState(),
									this,
									DelegatingSqmAliasedNodeCollector::new,
									currentClauseStack::getCurrent,
									deduplicateSelectionItems
							);
							final var collector =
									(DelegatingSqmAliasedNodeCollector)
											processingState.getSqlExpressionResolver();
							sqmQueryPartStack.push( queryGroup );
							pushProcessingState( processingState );

							try {
								newQueryParts.add( visitQueryPart( firstPart ) );

								collector.setSqmAliasedNodeCollector(
										(SqmAliasedNodeCollector)
												lastPoppedProcessingState.getSqlExpressionResolver()
								);

								// Before visiting the second query part, setup the CteStatement and register it
								final var tableGroupProducer = sqmCteTable.resolveTableGroupProducer(
												cteName,
												newQueryParts.get( 0 ).getFirstQuerySpec()
														.getSelectClause().getSqlSelections(),
												lastPoppedFromClauseIndex
								);
								final var cteTable = new CteTable(
										cteName,
										tableGroupProducer,
										tableGroupProducer.determineCteColumns()
								);

								final var cteStatement = new CteStatement(
										cteTable,
										new SelectStatement( subCteContainer, group, emptyList() ),
										sqmCteStatement.getMaterialization(),
										sqmCteStatement.getSearchClauseKind(),
										visitSearchBySpecifications( cteTable, sqmCteStatement.getSearchBySpecifications() ),
										createCteColumn( sqmCteStatement.getSearchAttributeName(), stringType ),
										visitCycleColumns( cteTable, sqmCteStatement.getCycleAttributes() ),
										createCteColumn( sqmCteStatement.getCycleMarkAttributeName(), cycleMarkType ),
										createCteColumn( sqmCteStatement.getCyclePathAttributeName(), stringType ),
										cycleLiteral,
										noCycleLiteral
								);
								oldCteContainer.addCteStatement( cteStatement );

								// Finally, visit the second part, which is potentially the recursive part
								newQueryParts.add( visitQueryPart( secondPart ) );
								return cteStatement;
							}
							finally {
								popProcessingStateStack();
								sqmQueryPartStack.pop();
							}
						}
						finally {
							this.cteContainer = oldCteContainer;
						}
					}
					break;
			}
		}
		final var statement = visitSelectStatement( selectStatement );
		final var tableGroupProducer = sqmCteTable.resolveTableGroupProducer(
						cteName,
						statement.getQuerySpec().getSelectClause().getSqlSelections(),
						lastPoppedFromClauseIndex
		);
		final var cteTable = new CteTable(
				cteName,
				tableGroupProducer,
				tableGroupProducer.determineCteColumns()
		);

		final var cteStatement = new CteStatement(
				cteTable,
				statement,
				sqmCteStatement.getMaterialization(),
				sqmCteStatement.getSearchClauseKind(),
				visitSearchBySpecifications( cteTable, sqmCteStatement.getSearchBySpecifications() ),
				createCteColumn( sqmCteStatement.getSearchAttributeName(), stringType ),
				visitCycleColumns( cteTable, sqmCteStatement.getCycleAttributes() ),
				createCteColumn( sqmCteStatement.getCycleMarkAttributeName(), cycleMarkType ),
				createCteColumn( sqmCteStatement.getCyclePathAttributeName(), stringType ),
				cycleLiteral,
				noCycleLiteral
		);
		cteContainer.addCteStatement( cteStatement );
		return cteStatement;
	}

	private SelectStatement visitSelectStatement(SqmSelectQuery<?> selectStatement) {
		if ( selectStatement instanceof SqmSubQuery<?> subquery ) {
			return visitSubQueryExpression( subquery );
		}
		else if ( selectStatement instanceof SqmSelectStatement<?> select ) {
			return visitSelectStatement( select );
		}
		else {
			throw new AssertionFailure( "Unrecognized select statemengt type" );
		}
	}

	private String getCteName(SqmCteTable<?> sqmCteTable) {
		final String name = sqmCteTable.getName();
		if ( cteNameMapping == null ) {
			cteNameMapping = new HashMap<>();
		}
		final String key = sqmCteTable.getCteName();
		final String generatedCteName = cteNameMapping.get( key );
		if ( generatedCteName != null ) {
			return generatedCteName;
		}
		else {
			final String generatedName = name != null
					? generateCteName( name )
					: generateCteName( "cte" + cteNameMapping.size() );
			// route the CTE name through the IdentifierHelper so it gets the same quoting
			// treatment (reserved words, global/auto quoting) as any other identifier
			final String cteName = getSessionFactory().getJdbcServices().getJdbcEnvironment()
					.getIdentifierHelper().toIdentifier( generatedName ).render( getDialect() );
			cteNameMapping.put( key, cteName );
			return cteName;
		}
	}

	private String generateCteName(String baseName) {
		String name = baseName;
		int maxTries = 5;
		for ( int i = 0; i < maxTries; i++ ) {
			if ( !cteNameMapping.containsKey( name ) ) {
				return name;
			}
			name = baseName + "_" + i;
		}
		throw new InterpretationException( null,
				String.format(
						"Couldn't generate CTE name for base name [%s] after %d tries",
						baseName,
						maxTries
				)
		);
	}

	private Literal getLiteral(SqmLiteral<?> value) {
		return value == null ? null : (Literal) visitLiteral( value );
	}

	protected List<SearchClauseSpecification> visitSearchBySpecifications(
			CteTable cteTable,
			List<JpaSearchOrder> searchBySpecifications) {
		if ( searchBySpecifications == null || searchBySpecifications.isEmpty() ) {
			return null;
		}
		else {
			final int size = searchBySpecifications.size();
			final List<SearchClauseSpecification> searchClauseSpecifications = new ArrayList<>( size );
			for ( int i = 0; i < size; i++ ) {
				final var specification = searchBySpecifications.get( i );
				forEachCteColumn(
						cteTable,
						(SqmCteTableColumn) specification.getAttribute(),
						cteColumn -> searchClauseSpecifications.add(
								new SearchClauseSpecification(
										cteColumn,
										specification.getSortOrder(),
										specification.getNullPrecedence()
								)
						)
				);
			}
			return searchClauseSpecifications;
		}
	}

	protected CteColumn createCteColumn(String cteColumn, JdbcMapping jdbcMapping) {
		return cteColumn == null ? null : new CteColumn( cteColumn, jdbcMapping );
	}

	protected void forEachCteColumn(CteTable cteTable, SqmCteTableColumn cteColumn, Consumer<CteColumn> consumer) {
		final var cteColumns = cteTable.getCteColumns();
		final int size = cteColumns.size();
		for ( int i = 0; i < size; i++ ) {
			final var column = cteColumns.get( i );
			final String columnName = column.getColumnExpression();
			final String sqmName = cteColumn.getName();
			final int length = sqmName.length();
			if ( columnName.regionMatches( 0, sqmName, 0, length )
					&& ( columnName.length() == length
						|| columnName.charAt( length ) == '_' ) ) {
				consumer.accept( column );
			}
		}
	}

	protected List<CteColumn> visitCycleColumns(CteTable cteTable, List<JpaCteCriteriaAttribute> cycleColumns) {
		if ( cycleColumns == null || cycleColumns.isEmpty() ) {
			return null;
		}
		else {
			final int size = cycleColumns.size();
			final List<CteColumn> columns = new ArrayList<>( size );
			for ( int i = 0; i < size; i++ ) {
				forEachCteColumn(
						cteTable,
						(SqmCteTableColumn) cycleColumns.get( i ),
						columns::add
				);
			}
			return columns;
		}
	}

	@Override
	public CteContainer visitCteContainer(SqmCteContainer consumer) {
		final var sqmCteStatements = consumer.getCteStatements();
		cteContainer = new CteContainerImpl( cteContainer );
		if ( !sqmCteStatements.isEmpty() ) {
			final boolean originalDeduplicateSelectionItems = deduplicateSelectionItems;
			deduplicateSelectionItems = false;
			currentClauseStack.push( Clause.WITH );
			for ( var sqmCteStatement : sqmCteStatements ) {
				visitCteStatement( sqmCteStatement );
			}
			currentClauseStack.pop();
			deduplicateSelectionItems = originalDeduplicateSelectionItems;
			// Avoid leaking the processing state from CTEs to upper levels
			lastPoppedFromClauseIndex = null;
			lastPoppedProcessingState = null;
		}
		return cteContainer;
	}

	@Override
	@Nonnull
	public QueryPart visitQueryPart(SqmQueryPart<?> queryPart) {
		return (QueryPart) visitWithRequiredResult( queryPart );
	}

	@Override
	public QueryGroup visitQueryGroup(SqmQueryGroup<?> queryGroup) {
		final var queryParts = queryGroup.getQueryParts();
		final int size = queryParts.size();
		final List<QueryPart> newQueryParts = new ArrayList<>( size );
		final var group = new QueryGroup(
				getProcessingStateStack().isEmpty(),
				queryGroup.getSetOperator(),
				newQueryParts
		);

		final var originalTrackedFetchSelectionsForGroup = trackedFetchSelectionsForGroup;
		final var orderByClause = queryGroup.getOrderByClause();
		if ( orderByClause != null && !queryGroup.isOrderByInherited() && orderByClause.hasPositionalSortItem() ) {
			trackSelectionsForGroup = true;
			// Find the order by elements which refer to attributes of the selections
			// and register the navigable paths so that a list of SqlSelection is tracked for the fetch
			Map<NavigablePath, Map.Entry<Integer, List<SqlSelection>>> trackedFetchSelectionsForGroup = null;
			for ( var sortSpecification : orderByClause.getSortSpecifications() ) {
				if ( sortSpecification.getExpression() instanceof SqmAliasedNodeRef nodeRef ) {
					final var navigablePath = nodeRef.getNavigablePath();
					if ( navigablePath != null ) {
						if ( trackedFetchSelectionsForGroup == null ) {
							// keep tracking the selections of an enclosing query group
							trackedFetchSelectionsForGroup = new HashMap<>( originalTrackedFetchSelectionsForGroup );
						}
						trackedFetchSelectionsForGroup.putIfAbsent( navigablePath,
								new AbstractMap.SimpleEntry<>( nodeRef.getPosition() - 1, new ArrayList<>() ) );
					}
				}
			}

			if ( trackedFetchSelectionsForGroup != null ) {
				this.trackedFetchSelectionsForGroup = trackedFetchSelectionsForGroup;
			}
		}

		final var processingState = new SqlAstQueryPartProcessingStateImpl(
				group,
				getCurrentProcessingState(),
				this,
				DelegatingSqmAliasedNodeCollector::new,
				currentClauseStack::getCurrent,
				deduplicateSelectionItems
		);
		final var collector =
				(DelegatingSqmAliasedNodeCollector)
						processingState.getSqlExpressionResolver();
		sqmQueryPartStack.push( queryGroup );
		pushProcessingState( processingState );

		FromClauseIndex firstQueryPartIndex = null;
		SqlAstProcessingState firstPoppedProcessingState = null;
		try {
			newQueryParts.add( visitQueryPart( queryParts.get( 0 ) ) );

			firstQueryPartIndex = lastPoppedFromClauseIndex;
			firstPoppedProcessingState = lastPoppedProcessingState;
			collector.setSqmAliasedNodeCollector(
					(SqmAliasedNodeCollector)
							lastPoppedProcessingState.getSqlExpressionResolver()
			);

			if ( queryGroup.isOrderByInherited() ) {
				group.setOrderByInherited( true );
				newQueryParts.get( 0 ).visitSortSpecifications( group::addSortSpecification );
			}
			visitOrderByOffsetAndFetch( queryGroup, group );
			if ( canPushPaginationDown( queryGroup, group ) ) {
				// The fetch joins can only be moved out of the operands once every
				// one of them has been built, see transformCollectionFetches()
				applyPushedDownOffsetAndFetch( queryGroup, group );
			}

			trackSelectionsForGroup = false;
			trackedFetchSelectionsForGroup = emptyMap();
			for ( int i = 1; i < size; i++ ) {
				newQueryParts.add( visitQueryPart( queryParts.get( i ) ) );
			}
			return group;
		}
		finally {
			trackedFetchSelectionsForGroup = originalTrackedFetchSelectionsForGroup;
			popProcessingStateStack();
			sqmQueryPartStack.pop();
			lastPoppedFromClauseIndex = firstQueryPartIndex;
			lastPoppedProcessingState = firstPoppedProcessingState;
		}
	}

	@Override
	public QuerySpec visitQuerySpec(SqmQuerySpec<?> sqmQuerySpec) {
		final boolean topLevel = getProcessingStateStack().isEmpty();
		final var sqlQuerySpec = new QuerySpec( topLevel, sqmQuerySpec.getFromClause().getNumberOfRoots() );

		final var originalAdditionalRestrictions = additionalRestrictions;
		additionalRestrictions = null;
		final boolean oldInNestedContext = inNestedContext;
		inNestedContext = false;

		final var processingState = createProcessingState( sqmQuerySpec, sqlQuerySpec );

		final boolean originalDeduplicateSelectionItems = deduplicateSelectionItems;
		final var originalSyntheticTableGroupDescriptor = syntheticTableGroupDescriptor;
		syntheticTableGroupDescriptor = null;
		sqmQueryPartStack.push( sqmQuerySpec );
		// In sub-queries, we can never deduplicate the selection items as that might change semantics
		deduplicateSelectionItems = false;
		pushProcessingState( processingState );
		queryTransformers.push( new ArrayList<>() );

		try {
			final var querySpec = querySpec( sqmQuerySpec, sqlQuerySpec, topLevel, processingState );
			if ( syntheticTableGroupDescriptor != null ) {
				querySpec.getFromClause().addRoot(
						new StandardTableGroup(
								true,
								null,
								null,
								null,
								new NamedTableReference(
										syntheticTableGroupDescriptor.tableExpression(),
										syntheticTableGroupDescriptor.identificationVariable()
								),
								null,
								getSessionFactory()
						)
				);
			}
			return querySpec;
		}
		finally {
			if ( additionalRestrictions != null ) {
				sqlQuerySpec.applyPredicate( additionalRestrictions );
			}
			additionalRestrictions = originalAdditionalRestrictions;
			inNestedContext = oldInNestedContext;
			popProcessingStateStack();
			queryTransformers.pop();
			sqmQueryPartStack.pop();
			deduplicateSelectionItems = originalDeduplicateSelectionItems;
			syntheticTableGroupDescriptor = originalSyntheticTableGroupDescriptor;
		}
	}

	@Nonnull
	private SqlAstQueryPartProcessingStateImpl createProcessingState(
			SqmQuerySpec<?> sqmQuerySpec, QuerySpec sqlQuerySpec) {
		if ( trackAliasedNodePositions( sqmQuerySpec ) ) {
			return new SqlAstQueryPartProcessingStateImpl(
					sqlQuerySpec,
					getCurrentProcessingState(),
					this,
					resolver -> new SqmAliasedNodePositionTracker( resolver, sqmQuerySpec ),
					currentClauseStack::getCurrent,
					deduplicateSelectionItems
			);
		}
		else {
			return new SqlAstQueryPartProcessingStateImpl(
					sqlQuerySpec,
					getCurrentProcessingState(),
					this,
					currentClauseStack::getCurrent,
					deduplicateSelectionItems
			);
		}
	}

	private QuerySpec querySpec(
			SqmQuerySpec<?> sqmQuerySpec,
			QuerySpec sqlQuerySpec,
			boolean topLevel,
			SqlAstQueryPartProcessingStateImpl processingState) {
		// we want to visit the from-clause first
		visitFromClause( sqmQuerySpec.getFromClause() );

		visitSelectClause( sqmQuerySpec.getSelectClause() );

		final var whereClause = sqmQuerySpec.getWhereClause();
		if ( whereClause != null ) {
			sqlQuerySpec.applyPredicate( visitWhereClause( whereClause.getPredicate() ) );
		}

		sqlQuerySpec.setGroupByClauseExpressions( visitGroupByClause( sqmQuerySpec.getGroupByClauseExpressions() ) );

		final var havingClausePredicate = sqmQuerySpec.getHavingClausePredicate();
		if ( havingClausePredicate != null ) {
			final var havingPredicate = visitHavingClause( havingClausePredicate );
			if ( havingPredicate != null ) {
				sqlQuerySpec.setHavingClauseRestrictions( havingPredicate );
			}
		}

		visitOrderByOffsetAndFetch( sqmQuerySpec, sqlQuerySpec );

		if ( topLevel && statement instanceof SqmSelectStatement<?> ) {
			if ( orderByFragments != null ) {
				orderByFragments.forEach( entry -> entry.getKey().apply( sqlQuerySpec, entry.getValue(), this ) );
				orderByFragments = null;
			}
		}

		downgradeTreatUses( processingState );

		return applyTransformers( sqlQuerySpec );
	}

	/**
	 * Look for treated {@code SqmFrom} registrations that have uses of the untreated {@code SqmFrom}.
	 * These {@code SqmFrom} nodes are then not treat-joined but rather treated only in expressions.
	 * Consider the following two queries. The latter also uses the untreated {@code SqmFrom}, and
	 * hence has different semantics i.e. the treat is not filtering, but just applies where it's used.
	 *
	 * <pre>select a.id from Root r join treat(r.attribute as Subtype) a where a.id = 1</pre>
	 *
	 * <pre>select a.id from Root r join r.attribute a where treat(a as Subtype).id = 1</pre>
	 */
	private void downgradeTreatUses(SqlAstQueryPartProcessingStateImpl processingState) {
		processingState.getFromRegistrations().forEach( (key, value) -> {
			if ( value != null && value ) {
				downgradeTreatUses( getFromClauseIndex().getTableGroup( key.getNavigablePath() ) );
			}
		} );
	}

	private QuerySpec applyTransformers(QuerySpec sqlQuerySpec) {
		QuerySpec finalQuerySpec = sqlQuerySpec;
		final var transformers = queryTransformers.getCurrent();
		for ( var transformer : transformers ) {
			finalQuerySpec = transformer.transform( cteContainer, finalQuerySpec, this );
		}
		return finalQuerySpec;
	}

	private void registerQueryTransformer(CollectionFetchPaginationQueryTransformer transformer) {
		registerQueryTransformer( (container, querySpec, converter) -> {
			final var prepared = transformer.prepare( querySpec );
			if ( prepared == null ) {
				if ( transformer.isRequired() || !querySpec.isRoot() ) {
					throw new QueryException(
							"Cannot preserve query result rows while fetching collections for this query shape"
					);
				}
				return querySpec;
			}
			final boolean paginated = querySpec.isRoot() && querySpec.hasOffsetOrFetchClause();
			final var transformed = prepared.transform( container, querySpec, converter );
			paginationInDerivedTable |= paginated;
			return transformed;
		} );
	}

	private boolean trackAliasedNodePositions(SqmQuerySpec<?> sqmQuerySpec) {
		return trackSelectionsForGroup
			|| sqmQuerySpec.getOrderByClause() != null && sqmQuerySpec.getOrderByClause().hasPositionalSortItem()
			|| sqmQuerySpec.hasPositionalGroupItem()
			// Since JPA Criteria queries can use the same expression object in order or group by items,
			// we need to track the positions to be able to replace the expression in the items with alias references
			// Also see #resolveGroupOrOrderByExpression for more details
			|| statement.getQuerySource() == SqmQuerySource.CRITERIA
				&& ( sqmQuerySpec.getOrderByClause() != null || !sqmQuerySpec.getGroupByClauseExpressions().isEmpty() );
	}

	private void downgradeTreatUses(TableGroup tableGroup) {
		final var entityNameUses = tableGroupEntityNameUses.get( tableGroup );
		if ( entityNameUses != null ) {
			for ( var entry : entityNameUses.entrySet() ) {
				if ( entry.getValue().getKind() == EntityNameUse.UseKind.TREAT ) {
					entry.setValue( EntityNameUse.EXPRESSION );
				}
			}
		}
	}

	protected void visitOrderByOffsetAndFetch(SqmQueryPart<?> sqmQueryPart, QueryPart sqlQueryPart) {
		if ( sqmQueryPart.getOrderByClause() != null
				&& !( sqmQueryPart instanceof SqmQueryGroup<?> group && group.isOrderByInherited() ) ) {
			currentClauseStack.push( Clause.ORDER );
			inferrableTypeAccessStack.push( () -> null );
			try {
				for ( var sortSpecification : sqmQueryPart.getOrderByClause().getSortSpecifications() ) {
					final var specification = visitSortSpecification( sortSpecification );
					if ( specification != null ) {
						sqlQueryPart.addSortSpecification( specification );
					}
				}
			}
			finally {
				inferrableTypeAccessStack.pop();
				currentClauseStack.pop();
			}
		}

		if ( !sqlQueryPart.isRoot() && ( containsCollectionFetches || queryOptions.isLimitInMemoryEnabled() == TRUE )
				&& statement instanceof SqmSelectStatement<?> select
				&& sqmQueryPart == CollectionFetchPaginationHelper.nestedPage( select.getQueryPart() ) ) {
			// SqmResultPage applies this page together with the outer page.
			return;
		}

		if ( sqlQueryPart.isRoot() && sqlQueryPart == sqlQueryPart.getFirstQuerySpec()
				&& needsResultRowIdentifier( sqlQueryPart.getFirstQuerySpec() ) ) {
			if ( canPushPaginationDown( sqmQueryPart, sqlQueryPart.getFirstQuerySpec() ) ) {
				applyPushedDownOffsetAndFetch( sqmQueryPart, sqlQueryPart );
			}
			registerQueryTransformer( new CollectionFetchPaginationQueryTransformer( profileCollectionFetches ) );
		}
		else if ( ( sqlQueryPart.isRoot() || isWrappedResultQuerySpec( sqmQueryPart ) )
				&& sqlQueryPart == sqlQueryPart.getFirstQuerySpec()
				&& currentClauseStack.isEmpty()
				&& ( identifiesFetchedRows() || !implicitJoinsOfRows().isEmpty() ) ) {
			final var selectStatement = (SqmSelectStatement<?>) statement;
			// The results of a distinct query are its distinct selections, which are
			// found in memory as the query is read in full, and then paginated, and
			// so its rows are neither numbered nor identified
			final var querySpec = selectStatement.getQueryPart().getFirstQuerySpec();
			if ( selectStatement.usesDistinct() ) {
				if ( querySpec.computesAcrossRows() ) {
					// A value computed across rows is computed in a derived table, with the
					// fetched collections joined outside, so that the rows which they add
					// don't change it. The rows of the derived table are distinct, and so
					// are neither numbered nor paginated there.
					registerQueryTransformer( CollectionFetchPaginationQueryTransformer.forDistinctRows() );
				}
			}
			else {
				final var rowIdentifiers =
						ResultRowIdentifierQueryTransformer.create(
								querySpec.getFromElementsOfRows(),
								implicitJoinsOfRows(),
								getFromClauseAccess(),
								creationContext.getMappingMetamodel()
						);
				final String unidentifiedRows =
						unidentifiedRowsReason( rowIdentifiers, querySpec.computesAcrossRows() );
				final boolean paginatedInDerivedTable =
						canPushPaginationDown( sqmQueryPart, sqlQueryPart.getFirstQuerySpec() );
				if ( numbersRowsInDerivedTable( selectStatement, creationContext.getSessionFactory() )
						&& ( paginatedInDerivedTable || unidentifiedRows != null ) ) {
					// The rows of the query are numbered in a derived table, with the fetched
					// collections joined outside, so that the rows which they add to a row of
					// the query are merged into one result. This is required when the query
					// is paginated in the derived table, or when the identifiers of the
					// elements which make up a row don't identify it, or when a value is
					// computed across rows, which the rows a fetch adds would change.
					if ( paginatedInDerivedTable ) {
						applyPushedDownOffsetAndFetch( sqmQueryPart, sqlQueryPart );
					}
					registerQueryTransformer( new CollectionFetchPaginationQueryTransformer( true ) );
				}
				else if ( unidentifiedRows != null ) {
					throw new QueryException(
							"Query fetches a collection, but the rows of the query cannot be identified,"
									+ " since it " + unidentifiedRows + ", and the database"
									+ " cannot number the rows of a query"
					);
				}
				else if ( paginatedInDerivedTable ) {
					// Otherwise, the identifiers of the elements which make up a row identify
					// it, and the derived table which paginates the query holds them in place
					// of a row number
					applyPushedDownOffsetAndFetch( sqmQueryPart, sqlQueryPart );
					registerQueryTransformer( new CollectionFetchPaginationQueryTransformer( rowIdentifiers ) );
				}
				else {
					// Without a derived table the query selects the identifiers directly.
					registerQueryTransformer(
							queryOptions.isScrollExecution() ? rowIdentifiers::identifyRowsForScroll : rowIdentifiers
					);
				}
			}
		}
		else if ( sqlQueryPart.isRoot() && queryOptions.isLimitInMemoryEnabled() == TRUE ) {
			// Suppress SQL-level pagination for the top-level query so the runtime
			// can apply the requested slice in memory instead.
		}
		else if ( !containsCollectionFetches || !currentClauseStack.isEmpty() ) {
			applyOffsetAndFetch( sqmQueryPart, sqlQueryPart );
		}
		else if ( sqlQueryPart instanceof QuerySpec sqlQuerySpec
				&& canPushPaginationDown( sqmQueryPart, sqlQuerySpec ) ) {
			// Push the offset/fetch into a derived table over the root entity, leaving
			// the plural fetch joins on an outer query. See CollectionFetchPaginationQueryTransformer.
			applyPushedDownOffsetAndFetch( sqmQueryPart, sqlQueryPart );
			registerQueryTransformer(
					new CollectionFetchPaginationQueryTransformer(
							// A collection which the query joins is fetched once for each
							// row of that join, so that only the rows of one result of the
							// query may contribute its elements
							fetchesJoinedCollection && sqlQuerySpec.isRoot()
									&& canNumberQueryRows( creationContext.getSessionFactory() )
					)
			);
		}

		// The query plan can only paginate the results of the outermost query in memory.
		if ( containsCollectionFetches && !sqlQueryPart.isRoot()
				&& !sqlQueryPart.hasOffsetOrFetchClause()
				&& ( sqmQueryPart.getOffsetExpression() != null || sqmQueryPart.getFetchExpression() != null ) ) {
			throw new QueryException(
					"Query fetches a collection, but the 'limit' or 'offset' of a parenthesized query"
							+ " nested within it cannot be applied to its results"
			);
		}
	}

	/**
	 * Apply the offset and fetch which a derived table over the root entity is
	 * limited by. As in the SQL translator, a limit set via the query options
	 * replaces both the offset and the fetch clause of the root query.
	 */
	private void applyPushedDownOffsetAndFetch(
			@Nonnull SqmQueryPart<?> sqmQueryPart,
			@Nonnull QueryPart sqlQueryPart) {
		final var limit = queryOptions.peekOriginalLimit();
		if ( sqlQueryPart.isRoot() && limit != null && !limit.isEmpty() ) {
			applyQueryOptionsOffsetAndFetch( sqlQueryPart );
		}
		else {
			applyOffsetAndFetch( sqmQueryPart, sqlQueryPart );
		}
	}

	/**
	 * Decide how the rows of a set operation whose operands fetch collections are
	 * made into its results, since a fetch join never changes their number.
	 * <ul>
	 * <li>When the rows which repeat an entity are {@linkplain
	 *     SqmQueryGroup#mergesRepeatedEntities merged into one result}, as they are
	 *     for a set operation which removes duplicates, nothing identifies a row.
	 *     The set operation is moved into a derived table only to paginate it.
	 * <li>A {@code union all} whose every operand returns an entity just once
	 *     returns the entity once for each such operand, and so its results are
	 *     {@linkplain SqmQueryGroup#mergesRepeatedEntitiesOfEachOperand identified
	 *     by their operands}. If it is paginated by the database, its rows are
	 *     numbered in the derived table instead.
	 * <li>Any other set operation which retains duplicates might return an entity
	 *     any number of times, and so its rows are numbered in a derived table,
	 *     with the fetched collections joined outside it. If that isn't possible,
	 *     the query is rejected, since its results can't be told apart.
	 * </ul>
	 *
	 * @see CollectionFetchPaginationQueryTransformer#prepare(QueryGroup)
	 * @see QueryGroupResultRowIdentifier
	 */
	@Nonnull
	private QueryPart transformCollectionFetches(@Nonnull SqmQueryPart<?> sqmQueryPart, @Nonnull QueryPart queryPart) {
		if ( !( sqmQueryPart instanceof SqmQueryGroup<?> sqmQueryGroup )
				|| !( queryPart instanceof QueryGroup queryGroup )
				|| !queryGroup.isRoot()
				|| !containsCollectionFetches
				|| !firstOperandFetchesCollection( sqmQueryGroup, queryGroup.getFirstQuerySpec().getFromClause() ) ) {
			return queryPart;
		}
		// A limit is only pushed down to such a set operation to be applied in a
		// derived table. If it is not, the query plan paginates the results in memory.
		final boolean paginated = queryGroup.hasOffsetOrFetchClause();
		// An implicit join of a collection is a join of the rows of its operand, and
		// each of its rows is a result, so that the operand might return an entity
		// any number of times, even though the query itself does not reveal it
		final boolean implicitJoinsOfRows = hasImplicitJoinOfRows( queryGroup );
		// The results of a set operation which removes duplicates are never told apart
		final boolean merged = !sqmQueryGroup.retainsDuplicates()
				|| !implicitJoinsOfRows && sqmQueryGroup.mergesRepeatedEntities();
		final boolean identifiedByOperand = !merged && !implicitJoinsOfRows
				&& sqmQueryGroup.mergesRepeatedEntitiesOfEachOperand();
		final String unnumberedRows = merged ? null : unnumberedRowsReason( sqmQueryGroup );
		final boolean numbered = !merged && unnumberedRows == null && ( paginated || !identifiedByOperand );
		if ( numbered || merged && paginated ) {
			final var transformer = CollectionFetchPaginationQueryTransformer.forQueryGroup( numbered );
			final var prepared = transformer.prepare( queryGroup );
			if ( prepared != null ) {
				paginationInDerivedTable = paginated;
				return prepared.apply( this );
			}
		}
		if ( identifiedByOperand ) {
			QueryGroupResultRowIdentifier.identifyRows(
					sqmQueryGroup,
					queryGroup,
					getTypeConfiguration().getBasicTypeForJavaType( Integer.class )
			);
		}
		else if ( !merged ) {
			throw new QueryException(
					"Query fetches a collection, but the rows of the set operation cannot be identified, "
							+ ( unnumberedRows != null
									? unnumberedRows
									: "since its fetched collections cannot be joined to a derived table"
											+ " which numbers the rows of its operands" )
			);
		}
		return queryGroup;
	}

	/// Whether a root of the first operand of the given set operation fetches a
	/// collection. The root of an operand with a limit of its own is a derived
	/// table over its entity, to which the fetched collections are joined.
	private static boolean firstOperandFetchesCollection(
			@Nonnull SqmQueryGroup<?> sqmQueryGroup,
			@Nonnull FromClause fromClause) {
		final var firstOperand = sqmQueryGroup.getFirstQuerySpec();
		return sqmQueryGroup.getQueryParts().size() > 1
			&& ( firstOperand.getFetchExpression() != null || firstOperand.getOffsetExpression() != null )
				? hasPluralFetch( fromClause )
				: hasPluralFetchOnSomeRoot( fromClause );
	}

	/// Whether an operand of the given set operation has an [implicit join of a
	/// collection][#implicitJoinsOfRows] which is a join of its rows, and not a
	/// join of a subquery.
	private boolean hasImplicitJoinOfRows(@Nonnull QueryGroup queryGroup) {
		return !implicitCollectionJoins.isEmpty()
			&& queryGroup.queryQuerySpecs( operand -> operand.getFromClause().queryTableGroups(
					tableGroup -> tableGroup instanceof PluralTableGroup pluralTableGroup
							&& implicitCollectionJoins.contains( pluralTableGroup ) ? TRUE : null
			) ) != null;
	}

	/**
	 * Why the rows of the given set operation, which fetches a collection, can't
	 * be numbered in a derived table, with the fetched collections joined outside
	 * it, or {@code null} if they can.
	 */
	private @Nullable String unnumberedRowsReason(@Nonnull SqmQueryGroup<?> queryGroup) {
		if ( !canNumberQueryRows( creationContext.getSessionFactory() ) ) {
			return "and the database cannot number the rows of a query";
		}
		else if ( !getDialect().getSetOperationSupport().supports( UNION_IN_SUBQUERY ) ) {
			return "and the database does not support a set operation in a subquery";
		}
		else {
			final String reason = CollectionFetchPaginationHelper.getUnsupportedOperandsReason( queryGroup );
			return reason == null ? null : "since " + reason;
		}
	}

	private void applyOffsetAndFetch(SqmQueryPart<?> sqmQueryPart, QueryPart sqlQueryPart) {
		inferrableTypeAccessStack.push( () -> getTypeConfiguration().getBasicTypeForJavaType( Integer.class ) );
		final var offsetExpression = visitOffsetExpression( sqmQueryPart.getOffsetExpression() );
		if ( offsetExpression != null ) {
			sqlQueryPart.setOffsetClauseExpression( offsetExpression );
		}
		final var fetchClauseType = sqmQueryPart.getFetchClauseType();
		if ( fetchClauseType == FetchClauseType.PERCENT_ONLY
			|| fetchClauseType == FetchClauseType.PERCENT_WITH_TIES ) {
			inferrableTypeAccessStack.pop();
			inferrableTypeAccessStack.push( () -> getTypeConfiguration().getBasicTypeForJavaType( Double.class ) );
		}
		final var fetchExpression = visitFetchExpression( sqmQueryPart.getFetchExpression() );
		if ( fetchExpression != null ) {
			sqlQueryPart.setFetchClauseExpression( fetchExpression, fetchClauseType );
		}
		inferrableTypeAccessStack.pop();
	}

	private boolean needsResultRowIdentifier(@Nonnull QuerySpec sqlQuerySpec) {
		return preserveQueryRows
			&& !profileCollectionFetches.isEmpty()
			&& !( rootIdentifiesQueryRows && isEveryProfileCollectionFetchedOnRoot( sqlQuerySpec ) );
	}

	/**
	 * Whether every collection fetched by a fetch profile belongs to the root of
	 * the given query. A collection of an associated entity is shared by every
	 * root with that entity, and then only the rows of one result of the query
	 * may contribute its elements, which requires that the rows are numbered.
	 */
	private boolean isEveryProfileCollectionFetchedOnRoot(@Nonnull QuerySpec sqlQuerySpec) {
		final var roots = sqlQuerySpec.getFromClause().getRoots();
		if ( roots.size() != 1 ) {
			return false;
		}
		final var rootPath = roots.get( 0 ).getNavigablePath();
		final var fromClauseIndex = getFromClauseIndex();
		for ( var collectionTableGroup : profileCollectionFetches ) {
			var ownerPath = collectionTableGroup.getNavigablePath().getParent();
			while ( ownerPath != null && !ownerPath.equals( rootPath ) ) {
				// An embeddable belongs to the entity which holds it
				final var ownerTableGroup = fromClauseIndex.findTableGroup( ownerPath );
				if ( ownerTableGroup == null || !ownerTableGroup.isVirtual() ) {
					return false;
				}
				ownerPath = ownerPath.getParent();
			}
			if ( ownerPath == null ) {
				return false;
			}
		}
		return true;
	}

	private boolean canPushPaginationDown(SqmQueryPart<?> sqmQueryPart, QuerySpec sqlQuerySpec) {
		// At least one root must contribute a plural fetched join, otherwise the
		// limit semantics are unaffected and the rewrite is pointless. Secondary
		// tables and joined-inheritance subtype tables come along inside the inner
		// derived table; their columns get absorbed into the column-list and outer
		// references rewritten.
		final var fromClause = sqlQuerySpec.getFromClause();
		// When the rows of the query are identified, they are numbered in the derived
		// table, or else every root is an entity whose identifier the derived table
		// holds. Either way, the derived table holds every root of the query, whether
		// the root is an entity, a subquery, a CTE, or a set-returning function.
		// Otherwise, the root contributing the collection fetch must be an entity,
		// whose primary table columns the derived table exposes. Other roots stay
		// inside the derived table, which projects any of their columns that the
		// outer query needs.
		return ( sqlQuerySpec.isRoot() && identifiesFetchedRows()
						? hasPluralFetch( fromClause )
						: hasPluralFetchOnSomeRoot( fromClause ) )
			&& isPaginatedInDerivedTable( sqmQueryPart, sqlQuerySpec.isRoot() );
	}

	/**
	 * Whether the pagination of the given query is applied in a derived table
	 * over its roots, if the query turns out to fetch a collection.
	 */
	private boolean isPaginatedInDerivedTable(@Nonnull SqmQueryPart<?> sqmQueryPart, boolean root) {
		// The limit of an operand of a set operation is never applied in memory
		if ( root && queryOptions.isLimitInMemoryEnabled() == TRUE
				|| !CollectionFetchPaginationHelper.isEligibleForDerivedTable( sqmQueryPart, getDialect() ) ) {
			return false;
		}
		else if ( root && identifiesFetchedRows()
				&& !paginatesRowsInDerivedTable( (SqmSelectStatement<?>) statement ) ) {
			// The results of the query are its distinct selections, which the caller
			// finds in memory, and so the caller also paginates the query in memory
			return false;
		}
		else if ( sqmQueryPart.getFetchExpression() != null || sqmQueryPart.getOffsetExpression() != null ) {
			return true;
		}
		else {
			// Query options limit the whole query, never an operand of a set operation.
			return root && !queryOptions.peekOriginalLimit().isEmpty();
		}
	}

	private boolean canPushPaginationDown(
			@Nonnull SqmQueryGroup<?> sqmQueryGroup,
			@Nonnull QueryGroup sqlQueryGroup
	) {
		if ( !sqlQueryGroup.isRoot()
				|| !containsCollectionFetches
				|| !currentClauseStack.isEmpty()
				|| queryOptions.isLimitInMemoryEnabled() == TRUE
				|| !CollectionFetchPaginationHelper.isEligibleForDerivedTable( sqmQueryGroup, getDialect() )
				|| !hasPluralFetchOnSomeRoot( sqlQueryGroup.getFirstQuerySpec().getFromClause() ) ) {
			return false;
		}
		return sqmQueryGroup.getFetchExpression() != null
			|| sqmQueryGroup.getOffsetExpression() != null
			|| !queryOptions.peekOriginalLimit().isEmpty();
	}

	private static boolean hasPluralFetch(FromClause fromClause) {
		for ( var root : fromClause.getRoots() ) {
			if ( hasFetchedPluralReachable( root ) ) {
				return true;
			}
		}
		return false;
	}

	private static boolean hasPluralFetchOnSomeRoot(FromClause fromClause) {
		for ( var root : fromClause.getRoots() ) {
			if ( hasFetchedPluralReachable( root ) ) {
				// This is also the primary root chosen by the transformer.
				return root.getModelPart() instanceof EntityMappingType;
			}
		}
		return false;
	}

	private void applyQueryOptionsOffsetAndFetch(QueryPart sqlQueryPart) {
		final var limit = queryOptions.peekOriginalLimit();
		if ( limit != null && !limit.isEmpty() ) {
			// Always emit both parameters so the cached plan works for any combination of
			// setFirstResult/setMaxResults values; the parameter binders default firstRow
			// to 0 and maxRows to Integer.MAX_VALUE when the corresponding option is not set.
			sqlQueryPart.setOffsetClauseExpression(
					JdbcParameterFactory.queryOffset( getTypeConfiguration() )
			);
			sqlQueryPart.setFetchClauseExpression(
					JdbcParameterFactory.queryLimit( getTypeConfiguration() ),
					FetchClauseType.ROWS_ONLY
			);
		}
	}

	private TableGroup findTableGroupByPath(NavigablePath navigablePath) {
		return getFromClauseAccess().getTableGroup( navigablePath );
	}

	private Consumer<NavigablePath> rootPathsForLockingCollector;

	@Override
	public SelectClause visitSelectClause(SqmSelectClause selectClause) {
		final var previousRootPathsForLockingCollector = rootPathsForLockingCollector;
		currentClauseStack.push( Clause.SELECT );
		try {
			final var querySpec = currentQuerySpec();
			final var sqlSelectClause = querySpec.getSelectClause();
			if ( contributesToTopLevelSelectClause() ) {
				// Include every arm of a top-level set query, but not nested subqueries.
				rootPathsForLockingCollector = querySpec::applyRootPathForLocking;
			}
			else {
				rootPathsForLockingCollector = null;
			}
			if ( selectClause.getSelections().isEmpty() ) {
				final var implicitSelection =
						determineImplicitSelection( (SqmQuerySpec<?>) getCurrentSqmQueryPart() );
				visitSelection( 0, new SqmSelection<>( implicitSelection, implicitSelection.nodeBuilder() ) );
			}
			else {
				final var selections = selectClause.getSelections();
				for ( int i = 0; i < selections.size(); i++ ) {
					visitSelection( i, selections.get( i ) );
				}
			}
			sqlSelectClause.makeDistinct( selectClause.isDistinct() );
			return sqlSelectClause;
		}
		finally {
			rootPathsForLockingCollector = previousRootPathsForLockingCollector;
			currentClauseStack.pop();
		}
	}

	protected SqmFrom<?, ?> determineImplicitSelection(SqmQuerySpec<?> querySpec) {
		// Note that this is different from org.hibernate.query.hql.internal.SemanticQueryBuilder.buildInferredSelectClause
		return querySpec.getFromClause().getRoots().get( 0 );
	}

	@Override
	public Void visitSelection(SqmSelection<?> sqmSelection) {
		visitSelection(
				getCurrentSqmQueryPart().getFirstQuerySpec().getSelectClause()
						.getSelections().indexOf( sqmSelection ),
				sqmSelection
		);
		return null;
	}

	private void visitSelection(int index, SqmSelection<?> sqmSelection) {
		collectRootPathsForLocking( sqmSelection );
		inferTargetPath( index );
		callResultProducers( resultProducers( sqmSelection ) );
		if ( statement instanceof SqmInsertSelectStatement<?>
				&& contributesToTopLevelSelectClause() ) {
			inferrableTypeAccessStack.pop();
		}
	}

	private void collectRootPathsForLocking(SqmSelection<?> sqmSelection) {
		if ( rootPathsForLockingCollector != null ) {
			collectRootPathsForLocking( sqmSelection.getSelectableNode() );
		}
	}

	private void collectRootPathsForLocking(SqmSelectableNode<?> selectableNode) {
		// roughly speaking we only care about 2 cases here:
		//		1) entity path - the entity will be locked
		//		2) scalar path - the entity from which the path originates will be locked
		//
		// note, however, that we need to account for both cases as the argument to a dynamic instantiation

		if ( selectableNode instanceof SqmPath<?> selectedPath ) {
			collectRootPathsForLocking( selectedPath );
		}
		else if ( selectableNode instanceof SqmDynamicInstantiation<?> dynamicInstantiation ) {
			collectRootPathsForLocking( dynamicInstantiation );
		}
		else if ( selectableNode instanceof SqmJpaCompoundSelection<?> compoundSelection ) {
			compoundSelection.getSelectionItems().forEach( this::collectRootPathsForLocking );
		}
	}

	private void collectRootPathsForLocking(SqmPath<?> selectedPath) {
		assert rootPathsForLockingCollector != null;
		// Typically this comes from paths rooted in a CTE.
		// Regardless, without a path we cannot evaluate.
		if ( selectedPath != null ) {
			if ( selectedPath instanceof SqmTreatedPath<?, ?> treatedPath ) {
				// A treatment shares the underlying entity's table group and initializer path.
				collectRootPathsForLocking( treatedPath.getWrappedPath() );
			}
			else if ( selectedPath.getNodeType() instanceof EntityTypeImpl ) {
				rootPathsForLockingCollector.accept( selectedPath.getNavigablePath() );
			}
			else {
				collectRootPathsForLocking( selectedPath.getLhs() );
			}
		}
	}

	private void collectRootPathsForLocking(SqmDynamicInstantiation<?> dynamicInstantiation) {
		dynamicInstantiation.getArguments()
				.forEach( argument -> collectRootPathsForLocking( argument.getSelectableNode() ) );
	}

	private void inferTargetPath(int index) {
		// Only infer the type on the "top level" select clauses
		// todo: add WriteExpression handling
		if ( statement instanceof SqmInsertSelectStatement<?> insertSelectStatement
				&& contributesToTopLevelSelectClause() ) {
			// we infer the target path
			final var path = insertSelectStatement.getInsertionTargetPaths().get( index );
			inferrableTypeAccessStack.push( () -> determineValueMapping( path ) );
		}
	}

	private boolean contributesToTopLevelSelectClause() {
		return currentClauseStack.depth() == 1
			&& currentClauseStack.getCurrent() == Clause.SELECT;
	}

	private void callResultProducers(List<Map.Entry<String, DomainResultProducer<?>>> resultProducers) {
		final boolean needsDomainResults = domainResults != null && contributesToTopLevelSelectClause();
		final boolean collectDomainResults = collectDomainResults( needsDomainResults );
		resultProducers.forEach( (entry) -> {
			// this currentSqlSelectionCollector().next() is meant solely for resolving
			// literal reference to a selection-item in the order-by or group-by clause.
			// in the case of `DynamicInstantiation`, that ordering should ignore that
			// level here. Visiting the dynamic-instantiation will manage this for its
			// arguments
			final var domainResultProducer = entry.getValue();
			if ( !( domainResultProducer instanceof DynamicInstantiation<?> ) ) {
				currentSqlSelectionCollector().next();
			}

			if ( needsDomainResults ) {
				final var result = domainResultProducer.createDomainResult( entry.getKey(), this );
				currentQuerySpec().applyDomainResultForLocking( result );
				if ( collectDomainResults ) {
					domainResults.add( result );
				}
			}
			else {
				domainResultProducer.applySqlSelections( this );
			}
		} );
	}

	private boolean collectDomainResults(boolean needsDomainResults) {
		final var processingStateStack = getProcessingStateStack();
		if ( processingStateStack.depth() == 1 ) {
			return needsDomainResults;
		}
		else {
			final var current = processingStateStack.getCurrent();
			// Since we only want to create domain results for the first/left-most query spec within query groups,
			// we have to check if the current query spec is the left-most.
			// This is the case when all upper level in-flight query groups are still empty
			return needsDomainResults
				&& processingStateStack.findCurrentFirstWithParameter( current, BaseSqmToSqlAstConverter::stackMatchHelper ) == null;
		}
	}

	private List<Map.Entry<String, DomainResultProducer<?>>> resultProducers(SqmSelection<?> sqmSelection) {
		final var selectionNode = sqmSelection.getSelectableNode();
		if ( selectionNode instanceof SqmJpaCompoundSelection<?> selectableNode ) {
			final List<Map.Entry<String, DomainResultProducer<?>>> resultProducers =
					new ArrayList<>( selectableNode.getSelectionItems().size() );
			for ( var selectionItem : selectableNode.getSelectionItems() ) {
				if ( selectionItem instanceof SqmPath<?> path ) {
					prepareForSelection( path );
				}
				resultProducers.add(
						new AbstractMap.SimpleEntry<>( selectionItem.getAlias(),
								(DomainResultProducer<?>) selectionItem.accept( this ) )
				);
			}
			return resultProducers;

		}
		else {
			if ( selectionNode instanceof SqmPath<?> path ) {
				prepareForSelection( path );
			}
			return singletonList(
					new AbstractMap.SimpleEntry<>( sqmSelection.getAlias(),
						(DomainResultProducer<?>) selectionNode.accept( this ) )
			);
		}
	}

	protected Expression resolveGroupOrOrderByExpression(SqmExpression<?> groupByClauseExpression) {
		final int sqmPosition;
		final NavigablePath path;
		if ( groupByClauseExpression instanceof SqmAliasedNodeRef aliasedNodeRef ) {
			sqmPosition = aliasedNodeRef.getPosition() - 1;
			path = aliasedNodeRef.getNavigablePath();
		}
		else if ( statement.getQuerySource() == SqmQuerySource.CRITERIA && currentClauseStack.getCurrent() != Clause.OVER ) {
			// In JPA Criteria we could be using the same expression object for the group/order by and select item
			// We try to find the select item position for this expression here which is not necessarily just an optimization.
			// This is vital to enable the support for parameters in these expressions.
			// Databases usually don't know if a parameter marker will have the same value as another parameter marker
			// and due to that, a database usually complains when seeing something like
			// `select ?, count(*) from dual group by ?` saying that there is a missing group by for the first `?`
			// To avoid this issue, we determine the position and let the SqlAstTranslator handle the rest.
			// Usually it will render `select ?, count(*) from dual group by 1` if supported
			// or force rendering the parameter as literal instead so that the database can see the grouping is fine
			sqmPosition = indexOfExpression( getCurrentSqmQueryPart().getFirstQuerySpec(), groupByClauseExpression );
			path = null;
		}
		else {
			sqmPosition = -1;
			path = null;
		}
		final var expression = sqmPosition != -1
				? selectionExpressions( path, sqmPosition )
				: (Expression) groupByClauseExpression.accept( this );
		final var descriptor = syntheticTableGroupSupport.resolveSyntheticTableGroup(
				currentClauseStack.getCurrent(),
				expression
		);
		if ( descriptor != null ) {
			if ( syntheticTableGroupDescriptor != null && !syntheticTableGroupDescriptor.equals( descriptor ) ) {
				throw new IllegalStateException(
						"SyntheticTableGroupSupport returned incompatible descriptors for one query specification"
				);
			}
			syntheticTableGroupDescriptor = descriptor;
		}
		return expression;
	}

	private Expression selectionExpressions(NavigablePath path, int sqmPosition) {
		final var selections =
				path == null
						? currentSqlSelectionCollector().getSelections( sqmPosition )
						: trackedFetchSelectionsForGroup.get( path ).getValue();
		assert selections != null
				: String.format( Locale.ROOT, "No SqlSelections for SQM position `%s`", sqmPosition );
		final List<Expression> expressions = new ArrayList<>( selections.size() );
		for ( int i = 0; i < selections.size(); i++ ) {
			final var selectionExpression = selectionExpression( selections, i );
			if ( selectionExpression != null ) {
				expressions.add( selectionExpression );
			}
		}
		return expressions.size() == 1
				? expressions.get( 0 )
				: new SqlTuple( expressions, null );
	}

	private SqlSelectionExpression selectionExpression(List<SqlSelection> selections, int i) {
		final var selection = selections.get( i );
		// We skip duplicate selections which can occur when grouping/ordering by an entity alias.
		// Duplication happens because the primary key of an entity usually acts as FK target of collections
		// which is, just like the identifier itself, also registered as selection
		for ( int j = 0; j < i; j++ ) {
			if ( selections.get( j ) == selection ) {
				return null;
			}
		}
		return getCurrentSqmQueryPart() instanceof SqmQueryGroup<?>
				// Reusing the SqlSelection for query groups would be wrong because the aliases do no exist
				// So we have to use a literal expression in a new SqlSelection instance to refer to the position
				? sqlSelectionExpression( selection )
				: new SqlSelectionExpression( selection );
	}

	private SqlSelectionExpression sqlSelectionExpression(SqlSelection selection) {
		return new SqlSelectionExpression(
				new SqlSelectionImpl(
						selection.getJdbcResultSetIndex(),
						selection.getValuesArrayPosition(),
						new QueryLiteral<>(
								selection.getValuesArrayPosition(),
								basicType( Integer.class )
						),
						false
				)
		);
	}

	private int indexOfExpression(SqmQuerySpec<?> querySpec, SqmExpression<?> node) {
		final var selections = querySpec.getSelectClause().getSelections();
		if ( selections.isEmpty() ) {
			final var sqmRoots = querySpec.getRootList();
			// Otherwise it would have failed query validation before already
			assert sqmRoots.size() == 1;
			return node == sqmRoots.get( 0 ) ? 0 : -1;
		}
		else {
			final int result = indexOfExpression( 0, selections, node );
			return result < 0 ? -1 : result;
		}
	}

	private int indexOfExpression(int offset, List<? extends SqmAliasedNode<?>> selections, SqmExpression<?> node) {
		// The idea of this method is that we return the negated index of the position at which we found the node
		// and if we didn't find the node, we return the offset + size to allow for recursive invocation
		// Encoding this into the integer allows us to avoid some kind of mutable state to handle size/offset
		for ( int i = 0; i < selections.size(); i++ ) {
			final var selectableNode = selections.get( i ).getSelectableNode();
			if ( selectableNode instanceof SqmDynamicInstantiation<?> dynamicInstantiation ) {
				final int subResult = indexOfExpression(
						offset + i,
						dynamicInstantiation.getArguments(),
						node
				);
				if ( subResult >= 0 ) {
					return subResult;
				}
				offset = -subResult - i;
			}
			else if ( selectableNode instanceof SqmJpaCompoundSelection<?> compoundSelection ) {
				final var selectionItems = compoundSelection.getSelectionItems();
				for ( int j = 0; j < selectionItems.size(); j++ ) {
					if ( selectionItems.get( j ) == node ) {
						return offset + i + j;
					}
				}
				offset += selectionItems.size();
			}
			else {
				if ( selectableNode == node ) {
					return offset + i;
				}
			}
		}
		return -( offset + selections.size() );
	}

	@Override
	public List<Expression> visitGroupByClause(List<SqmExpression<?>> groupByClauseExpressions) {
		if ( !groupByClauseExpressions.isEmpty() ) {
			currentClauseStack.push( Clause.GROUP );
			inferrableTypeAccessStack.push( () -> null );
			try {
				final List<Expression> expressions = new ArrayList<>( groupByClauseExpressions.size() );
				for ( var groupByClauseExpression : groupByClauseExpressions ) {
					expressions.add( resolveGroupOrOrderByExpression( groupByClauseExpression ) );
				}
				return expressions;
			}
			finally {
				inferrableTypeAccessStack.pop();
				currentClauseStack.pop();
			}
		}
		return emptyList();
	}

	@Override
	public Predicate visitWhereClause(@Nullable SqmWhereClause whereClause) {
		return whereClause == null ? null : visitWhereClause( whereClause.getPredicate() );
	}

	private Predicate visitWhereClause(SqmPredicate sqmPredicate) {
		currentClauseStack.push( Clause.WHERE );
		inferrableTypeAccessStack.push( () -> null );
		try {
			return combinePredicates(
					sqmPredicate != null ? (Predicate) sqmPredicate.accept( this ) : null,
					consumeConjunctTreatTypeRestrictions()
			);
		}
		finally {
			inferrableTypeAccessStack.pop();
			currentClauseStack.pop();
		}
	}

	@Override
	@Nullable
	public Predicate visitHavingClause(@Nullable SqmPredicate sqmPredicate) {
		currentClauseStack.push( Clause.HAVING );
		inferrableTypeAccessStack.push( () -> null );
		try {
			return combinePredicates(
					sqmPredicate != null ? (Predicate) sqmPredicate.accept( this ) : null,
					consumeConjunctTreatTypeRestrictions()
			);
		}
		finally {
			inferrableTypeAccessStack.pop();
			currentClauseStack.pop();
		}
	}

	@Override
	@Nullable
	public Void visitOrderByClause(@Nullable SqmOrderByClause orderByClause) {
		super.visitOrderByClause( orderByClause );
		return null;
	}

	@Override
	public SortSpecification visitSortSpecification(SqmSortSpecification sortSpecification) {
		final var expression = resolveGroupOrOrderByExpression( sortSpecification.getSortExpression() );
		return expression == null
				? null
				: new SortSpecification(
						expression,
						sortSpecification.getSortDirection(),
						sortSpecification.getNullPrecedence(),
						sortSpecification.isIgnoreCase()
				);
	}

	@Override
	@Nullable
	public Expression visitOffsetExpression(@Nullable SqmExpression<?> expression) {
		if ( expression == null ) {
			return null;
		}
		else {
			currentClauseStack.push( Clause.OFFSET );
			try {
				return (Expression) expression.accept( this );
			}
			finally {
				currentClauseStack.pop();
			}
		}
	}

	@Override
	@Nullable
	public Expression visitFetchExpression(@Nullable SqmExpression<?> expression) {
		if ( expression == null ) {
			return null;
		}
		else {
			currentClauseStack.push( Clause.FETCH );
			try {
				return (Expression) expression.accept( this );
			}
			finally {
				currentClauseStack.pop();
			}
		}
	}


	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// FROM clause

	@Override
	public Void visitFromClause(SqmFromClause sqmFromClause) {
		currentClauseStack.push( Clause.FROM );
		try {
			// First, consume correlated roots, because these table groups can be used in join predicates of other from nodes
			sqmFromClause.visitRoots( this::consumeFromClauseCorrelatedRoot );
			sqmFromClause.visitRoots( this::consumeFromClauseRoot );
		}
		finally {
			currentClauseStack.pop();
		}
		return null;
	}

	protected void consumeFromClauseCorrelatedRoot(SqmRoot<?> sqmRoot) {
//		LOG.tracef( "Resolving SqmRoot [%s] to TableGroup", sqmRoot );
		final var fromClauseIndex = getFromClauseIndex();
//		if ( fromClauseIndex.isResolved( sqmRoot ) ) {
//			LOG.tracef( "Already resolved SqmRoot [%s] to TableGroup", sqmRoot );
//		}
		if ( !sqmRoot.isCorrelated() ) {
			return;
		}
		final var currentQuerySpec = currentQuerySpec();
		final var sessionFactory = getSessionFactory();
		final TableGroup tableGroup;
		final SqmFrom<?, ?> from = sqmRoot instanceof SqmCorrelatedRootJoin<?> rootJoin
				? rootJoin.getCorrelatedJoin()
				: sqmRoot;
		final var parentTableGroup = fromClauseIndex.findTableGroup( from.getCorrelationParent().getNavigablePath() );
		if ( parentTableGroup == null ) {
			throw new InterpretationException( null, "Access to from node '" + from.getCorrelationParent() + "' is not possible in from-clause subqueries, unless the 'lateral' keyword is used for the subquery!" );
		}
		if ( sqmRoot.containsOnlyInnerJoins() || !( from.getNodeType() instanceof EntityDomainType<?> entityType ) ) {
			// Inner joins can become roots with their predicates in WHERE. A correlation
			// to a derived row or other non-entity value has no entity root of its own.
			final var sqlAliasBase = sqlAliasBaseManager.createSqlAliasBase( parentTableGroup.getGroupAlias() );
			if ( parentTableGroup instanceof PluralTableGroup pluralTableGroup ) {
				final var correlatedPluralTableGroup = new CorrelatedPluralTableGroup(
						parentTableGroup,
						sqlAliasBase,
						currentQuerySpec,
						predicate -> additionalRestrictions = combinePredicates( additionalRestrictions, predicate ),
						sessionFactory
				);
				final var elementTableGroup = pluralTableGroup.getElementTableGroup();
				if ( elementTableGroup != null ) {
					final var correlatedElementTableGroup = new CorrelatedTableGroup(
							elementTableGroup,
							sqlAliasBase,
							currentQuerySpec,
							predicate -> additionalRestrictions = combinePredicates( additionalRestrictions, predicate ),
							sessionFactory
					);
					final var tableGroupJoin = new TableGroupJoin(
							elementTableGroup.getNavigablePath(),
							SqlAstJoinType.INNER,
							correlatedElementTableGroup
					);
					correlatedPluralTableGroup.registerElementTableGroup( tableGroupJoin );
				}
				final var indexTableGroup = pluralTableGroup.getIndexTableGroup();
				if ( indexTableGroup != null ) {
					final var correlatedIndexTableGroup = new CorrelatedTableGroup(
							indexTableGroup,
							sqlAliasBase,
							currentQuerySpec,
							predicate -> additionalRestrictions = combinePredicates( additionalRestrictions, predicate ),
							sessionFactory
					);
					final var tableGroupJoin = new TableGroupJoin(
							indexTableGroup.getNavigablePath(),
							SqlAstJoinType.INNER,
							correlatedIndexTableGroup
					);
					correlatedPluralTableGroup.registerIndexTableGroup( tableGroupJoin );
				}
				tableGroup = correlatedPluralTableGroup;
			}
			else {
				tableGroup = new CorrelatedTableGroup(
						parentTableGroup,
						sqlAliasBase,
						currentQuerySpec,
						predicate -> additionalRestrictions = combinePredicates( additionalRestrictions, predicate ),
						sessionFactory
				);
			}
		}
		else {
			final var entityDescriptor = resolveEntityPersister( entityType );
			// If we have non-inner joins against a correlated root, we must render the root with a correlation predicate
			tableGroup = entityDescriptor.createRootTableGroup(
					true,
					from.getNavigablePath(),
					from.getExplicitAlias(),
					null,
					() -> predicate -> {},
					this
			);
			final var outer = getActualTableGroup( parentTableGroup, from );
			final var path = from.getNavigablePath();
			additionalRestrictions = combinePredicates(
					additionalRestrictions,
					new ComparisonPredicate(
							correlationKey( entityDescriptor, outer, path ),
							ComparisonOperator.EQUAL,
							correlationKey( entityDescriptor, tableGroup, path )
					)
			);
			final var auxiliary = entityDescriptor.getAuxiliaryMapping();
			if ( auxiliary != null ) {
				additionalRestrictions = combinePredicates(
						additionalRestrictions,
						auxiliary.createCorrelationPredicate( entityDescriptor, tableGroup, outer )
				);
			}
			currentQuerySpec.getFromClause().addRoot( tableGroup );
		}
		fromClauseIndex.register( from, tableGroup );
		registerPluralTableGroupParts( tableGroup );
		if ( from instanceof SqmRoot<?> correlatedRoot ) {
			consumeJoins( correlatedRoot, fromClauseIndex, tableGroup );
		}
		else {
			consumeExplicitJoins( from, tableGroup );
		}
	}

	private static Expression correlationKey(EntityPersister entity, TableGroup group, NavigablePath path) {
		// A forced discriminator can make the root table primary on just one
		// side of the correlation. The subclass key may have different names.
		final var identifier = entity.isInherited()
				&& !entity.getMappedTableDetails().getTableName().equals( entity.getRootTableName() )
				&& group.getPrimaryTableReference().getTableReference( entity.getRootTableName() ) != null
				? entity.getRootEntityDescriptor().getIdentifierMapping()
				: entity.getIdentifierMapping();
		final var idPath = path.append( identifier.getNavigableRole().getNavigableName() );
		final int count = identifier.getJdbcTypeCount();
		if ( count == 1 ) {
			final var column = identifier.getSelectable( 0 );
			final var table = group.resolveTableReference( idPath, column.getContainingTableExpression() );
			return new ColumnReference( table, column );
		}
		final var columns = new ArrayList<ColumnReference>( count );
		identifier.forEachSelectable( (index, column) -> columns.add( new ColumnReference(
				group.resolveTableReference( idPath, column.getContainingTableExpression() ),
				column
		) ) );
		return new SqlTuple( columns, identifier );
	}

	protected void consumeFromClauseRoot(SqmRoot<?> sqmRoot) {
//		LOG.tracef( "Resolving SqmRoot [%s] to TableGroup", sqmRoot );
		final var fromClauseIndex = getFromClauseIndex();
//		if ( fromClauseIndex.isResolved( sqmRoot ) ) {
//			LOG.tracef( "Already resolved SqmRoot [%s] to TableGroup", sqmRoot );
//		}
		if ( sqmRoot.isCorrelated() ) {
			return;
		}
		final var currentQueryNodeProcessingState = currentQueryNodeProcessingState();
		final TableGroup tableGroup;
		if ( sqmRoot instanceof SqmDerivedRoot<?> derivedRoot ) {
			// Temporarily push an empty FromClauseIndex to disallow access to aliases from the top query
			// Only lateral subqueries are allowed to see the aliases
			fromClauseIndexStack.push( new FromClauseIndex( null ) );
			final var statement = (SelectStatement) visitWithRequiredResult( derivedRoot.getQueryPart() );
			fromClauseIndexStack.pop();
			final var tupleType = (AnonymousTupleType<?>) sqmRoot.getNodeType();
			final var sqlSelections =
					statement.getQueryPart().getFirstQuerySpec().getSelectClause().getSqlSelections();
			final var tableGroupProducer = tupleType.resolveTableGroupProducer(
					derivedRoot.getExplicitAlias(),
					sqlSelections,
					lastPoppedFromClauseIndex
			);
			final var columnNames = tableGroupProducer.getColumnNames();
			final var sqlAliasBase = getSqlAliasBaseGenerator().createSqlAliasBase(
					derivedRoot.getExplicitAlias() == null ? "derived" : derivedRoot.getExplicitAlias()
			);
			final String identifierVariable = sqlAliasBase.generateNewAlias();
			tableGroup = new QueryPartTableGroup(
					derivedRoot.getNavigablePath(),
					tableGroupProducer,
					statement,
					identifierVariable,
					columnNames,
					tableGroupProducer.getCompatibleTableExpressions(),
					false,
					true,
					getSessionFactory()
			);
		}
		else if ( sqmRoot instanceof SqmFunctionRoot<?> functionRoot ) {
			tableGroup = createFunctionTableGroup(
					functionRoot.getFunction(),
					functionRoot.getNavigablePath(),
					functionRoot.getExplicitAlias(),
					false,
					true,
					functionRoot.getReusablePath( CollectionPart.Nature.INDEX.getName() ) != null
			);
		}
		else if ( sqmRoot instanceof SqmCteRoot<?> cteRoot ) {
			tableGroup = createCteTableGroup(
					getCteName( cteRoot.getCte().getCteTable() ),
					cteRoot.getNavigablePath(),
					cteRoot.getExplicitAlias(),
					true
			);
		}
		else {
			final EntityPersister entityDescriptor = resolveEntityPersister( sqmRoot.getModel() );
			tableGroup = createEntityRoot( entityDescriptor, sqmRoot,
					predicate -> additionalRestrictions = combinePredicates( additionalRestrictions, predicate ),
					currentQueryNodeProcessingState::applyPredicate );
		}

//		LOG.tracef( "Resolved SqmRoot [%s] to new TableGroup [%s]", sqmRoot, tableGroup );

		registerSqmFromTableGroup( sqmRoot, tableGroup );
		currentQueryNodeProcessingState.getFromClause().addRoot( tableGroup );

		consumeJoins( sqmRoot, fromClauseIndex, tableGroup );
	}

	private void registerSqmFromTableGroup(SqmFrom<?, ?> sqmFrom, TableGroup tableGroup) {
		getFromClauseIndex().register( sqmFrom, tableGroup );
		// We also need to register the table group for the treats
		for ( var sqmTreat : sqmFrom.getSqmTreats() ) {
			getFromClauseAccess().registerTableGroup( sqmTreat.getNavigablePath(), tableGroup );
		}
	}

	private TableGroup createFunctionTableGroup(
			SqmSetReturningFunction<?> function,
			NavigablePath navigablePath,
			String explicitAlias,
			boolean lateral,
			boolean canUseInnerJoins,
			boolean withOrdinality) {
		if ( !lateral ) {
			// Temporarily push an empty FromClauseIndex to disallow access to aliases from the top query
			// Only lateral subqueries are allowed to see the aliases
			fromClauseIndexStack.push( new FromClauseIndex( null ) );
		}
		final boolean oldInNestedContext = inNestedContext;
		inNestedContext = true;
		final var oldFunctionImpliedResultTypeAccess = functionImpliedResultTypeAccess;
		functionImpliedResultTypeAccess = inferrableTypeAccessStack.getCurrent();
		inferrableTypeAccessStack.push( () -> null );
		try {
			final var sqlAliasBase = getSqlAliasBaseGenerator().createSqlAliasBase(
					explicitAlias == null ? "derived" : explicitAlias
			);
			final String identifierVariable = sqlAliasBase.generateNewAlias();
			return function.convertToSqlAst( navigablePath, identifierVariable, lateral, canUseInnerJoins, withOrdinality, this );
		}
		finally {
			inferrableTypeAccessStack.pop();
			functionImpliedResultTypeAccess = oldFunctionImpliedResultTypeAccess;
			inNestedContext = oldInNestedContext;
			if ( !lateral ) {
				fromClauseIndexStack.pop();
			}
		}
	}

	private TableGroup createCteTableGroup(
			String cteName,
			NavigablePath navigablePath,
			String explicitAlias,
			boolean canUseInnerJoins) {
		final var sqlAliasBase = getSqlAliasBaseGenerator().createSqlAliasBase(
				explicitAlias == null ? unquote( cteName, getDialect() ) : explicitAlias
		);
		final String identifierVariable = sqlAliasBase.generateNewAlias();
		final var cteStatement = cteContainer.getCteStatement( cteName );
		if ( cteStatement == null ) {
			throw new InterpretationException( null, "Could not find CTE for name '" + cteName + "'!" );
		}
		final var cteQueryPart = ( (SelectStatement) cteStatement.getCteDefinition() ).getQueryPart();
		// If the query part of the CTE is one which we are currently processing, then this is a recursive CTE
		if ( cteQueryPart instanceof QueryGroup && TRUE == processingStateStack.findCurrentFirstWithParameter( cteQueryPart, BaseSqmToSqlAstConverter::matchSqlAstWithQueryPart ) ) {
			cteStatement.setRecursive();
		}
		final var tableGroupProducer = cteStatement.getCteTable().getTableGroupProducer();
		return new CteTableGroup(
				canUseInnerJoins,
				navigablePath,
				sqlAliasBase,
				tableGroupProducer,
				new NamedTableReference( cteName, identifierVariable )
		);
	}

	protected void consumeJoins(SqmRoot<?> sqmRoot, FromClauseIndex fromClauseIndex, TableGroup tableGroup) {
		if ( sqmRoot.getOrderedJoins() == null ) {
			consumeExplicitJoins( sqmRoot, tableGroup );
		}
		else {
//			if ( LOG.isTraceEnabled() ) {
//				LOG.tracef( "Visiting explicit joins for '%s'", sqmRoot.getNavigablePath() );
//			}
			TableGroup lastTableGroup = tableGroup;
			for ( var join : sqmRoot.getOrderedJoins() ) {
				final var ownerTableGroup = getOwnerTableGroup( fromClauseIndex, tableGroup, join );
				assert ownerTableGroup != null;
				final var actualTableGroup = getActualTableGroup( ownerTableGroup, join );
				lastTableGroup = consumeExplicitJoin( join, lastTableGroup, actualTableGroup, false );
			}
		}
	}

	private static TableGroup getOwnerTableGroup(FromClauseIndex fromClauseIndex, TableGroup tableGroup, SqmJoin<?, ?> join) {
		if ( join.getLhs() == null ) {
			return tableGroup;
		}
		else {
			return fromClauseIndex.findTableGroup( join.getLhs().getNavigablePath() );
		}
	}

	private EntityPersister resolveEntityPersister(EntityDomainType<?> entityDomainType) {
		return getMappingMetamodel()
				.getEntityDescriptor( entityDomainType.getHibernateEntityName() );
	}

	private SqlAstQueryPartProcessingState getSqlAstQueryPartProcessingState() {
		return (SqlAstQueryPartProcessingState) getCurrentProcessingState();
	}

	/**
	 * Registers {@link EntityNameUse#PROJECTION} entity name uses for all entity valued path subtypes.
	 * If the path is a treat, registers {@link EntityNameUse#TREAT} for all treated subtypes instead.
	 */
	private void registerEntityNameProjectionUsage(SqmPath<?> projectedPath, TableGroup tableGroup) {
		if ( projectedPath instanceof SqmTreatedPath<?, ?> sqmTreatedPath ) {
			final var treatedType = sqmTreatedPath.getTreatTarget();
			registerEntityNameUsage( tableGroup, EntityNameUse.TREAT, treatedType.getTypeName(), true );
			if ( projectedPath instanceof SqmFrom<?, ?> ) {
				// Register that the TREAT uses for the SqmFrom node may not be downgraded
				getSqlAstQueryPartProcessingState().registerFromUsage(
						(SqmFrom<?, ?>) sqmTreatedPath.getWrappedPath(),
						false
				);
			}
		}
		else if ( projectedPath.getReferencedPathSource().getPathType() instanceof EntityDomainType<?> entityDomainType ) {
			registerEntityNameUsage( tableGroup, EntityNameUse.PROJECTION, entityDomainType.getTypeName(), true );
			if ( projectedPath instanceof SqmFrom<?, ?> sqmFrom ) {
				// Register that the TREAT uses for the SqmFrom node may not be downgraded
				getSqlAstQueryPartProcessingState().registerFromUsage( sqmFrom, true );
			}
		}
	}

	/**
	 * If the {@link SqmPath} has a {@link PersistentAttribute} as {@link SqmPathSource},
	 * this method determines the declaring entity type of the attribute and register a {@link EntityNameUse#EXPRESSION}
	 * for the given table group. If the parent path is a treat e.g. {@code treat(alias as Subtype).attribute},
	 * it will instead register a {@link EntityNameUse#TREAT} for the treated type.
	 */
	private void registerPathAttributeEntityNameUsage(SqmPath<?> sqmPath, TableGroup tableGroup) {
		final var parentPath = sqmPath.getLhs();
		if ( getCurrentProcessingState() instanceof SqlAstQueryPartProcessingState sqlAstQueryPartProcessingState ) {
			if ( parentPath instanceof SqmFrom<?, ?> sqmFrom ) {
				sqlAstQueryPartProcessingState.registerFromUsage( sqmFrom, true );
			}
			if ( sqmPath instanceof SqmFrom<?, ?> ) {
				sqlAstQueryPartProcessingState.registerFromUsage( (SqmFrom<?, ?>) sqmPath, true );
			}
		}
		if ( !( sqmPath instanceof SqmTreatedPath<?, ?> )
				&& tableGroup.getModelPart().getPartMappingType() instanceof EntityMappingType entityType
				&& sqmPath.getResolvedModel() instanceof PersistentAttribute<?, ?> ) {
			final String attributeName = sqmPath.getResolvedModel().getPathName();
			final EntityMappingType parentType;
			if ( parentPath instanceof SqmTreatedPath<?, ?> treatedPath ) {
				// A treated attribute usage i.e. `treat(alias as Subtype).attribute = 1`
				final var treatTarget = treatedPath.getTreatTarget();
				if ( treatTarget.getPersistenceType() == ENTITY ) {
					parentType = getMappingMetamodel().getEntityDescriptor( treatTarget.getTypeName() );
					// The following is an optimization to avoid rendering treat conditions into predicates.
					// Imagine an HQL predicate like `treat(alias as Subtype).attribute is null or alias.name = '...'`.
					// If the `attribute` is basic, we will render a case wrapper around the column expression
					// and hence we can safely skip adding the `type(alias) = Subtype and ...` condition to the SQL.
					final var entityNameUse =
							parentType.findSubPart( attributeName ).asBasicValuedModelPart() != null
									// We only apply this optimization for basic valued model parts for now
									? EntityNameUse.OPTIONAL_TREAT
									: EntityNameUse.BASE_TREAT;
					registerEntityNameUsage( tableGroup, entityNameUse, treatTarget.getTypeName() );
				}
				else {
					parentType = entityType;
				}
			}
			else {
				// A simple attribute usage e.g. `alias.attribute = 1`
				parentType = entityType;
			}
			final var attributeMapping = parentType.findAttributeMapping( attributeName );
			if ( attributeMapping == null ) {
				if ( attributeName.equals( parentType.getIdentifierMapping().getAttributeName() ) ) {
					if ( parentType.getIdentifierMapping() instanceof EmbeddableValuedModelPart ) {
						// Until HHH-16571 is fixed, we must also register an entity name use for the root entity descriptor name
						registerEntityNameUsage( tableGroup, EntityNameUse.EXPRESSION,
								parentType.getRootEntityDescriptor().getEntityName() );
					}
					registerEntityNameUsage( tableGroup, EntityNameUse.EXPRESSION,
							entityNameFromDiscriminatorMapping( parentType ) );
				}
				else {
					// If the attribute mapping can't be found on the declaring type and it is not the identifier,
					// this signals that we are working with an arbitrarily chosen attribute from a subclass.
					// Register entity name usages for all subtypes that declare the attribute with the same name then
					for ( var subMappingType : parentType.getSubMappingTypes() ) {
						if ( subMappingType.findDeclaredAttributeMapping( attributeName ) != null ) {
							registerEntityNameUsage( tableGroup, EntityNameUse.EXPRESSION, subMappingType.getEntityName() );
						}
					}
				}
			}
			else {
				registerEntityNameUsage( tableGroup, EntityNameUse.EXPRESSION,
						attributeMapping.findContainingEntityMapping().getEntityName() );
			}
		}
	}

	private static String entityNameFromDiscriminatorMapping(EntityMappingType parentType) {
		final var discriminator = parentType.getDiscriminatorMapping();
		// This is needed to preserve optimization for joined + discriminator inheritance
		// see JoinedSubclassEntityPersister#getIdentifierMappingForJoin
		return discriminator != null
			&& discriminator.hasPhysicalColumn()
			&& !parentType.getSubMappingTypes().isEmpty()
				? parentType.getRootEntityDescriptor().getEntityName()
				: parentType.getEntityName();
	}

	@Override
	public boolean supportsEntityNameUsage() {
		return true;
	}

	@Override
	public void registerEntityNameUsage(
			TableGroup tableGroup,
			EntityNameUse entityNameUse,
			String treatTargetTypeName) {
		registerEntityNameUsage(
				tableGroup,
				entityNameUse,
				treatTargetTypeName,
				entityNameUse.getKind() == EntityNameUse.UseKind.PROJECTION
		);
	}

	private void registerEntityNameUsage(
			TableGroup tableGroup,
			EntityNameUse entityNameUse,
			String treatTargetTypeName,
			boolean projection) {
		final EntityPersister persister;
		if ( tableGroup.getModelPart() instanceof EmbeddableValuedModelPart ) {
			persister = null;
			final var embeddableDomainType =
					getJpaMetamodel()
							.findEmbeddableType( treatTargetTypeName );
			if ( embeddableDomainType == null || !embeddableDomainType.isPolymorphic() ) {
				return;
			}
		}
		else {
			persister =
					getMappingMetamodel()
							.findEntityDescriptor( treatTargetTypeName );
			if ( persister == null || !persister.isPolymorphic() ) {
				return;
			}
		}
		final TableGroup actualTableGroup;
		final EntityNameUse finalEntityNameUse;
		if ( tableGroup instanceof CorrelatedTableGroup correlatedTableGroup ) {
			actualTableGroup = correlatedTableGroup.getCorrelatedTableGroup();
			// For correlated table groups we can't apply filters,
			// as the context is in which the use happens may only affect the result of the subquery
			finalEntityNameUse =
					entityNameUse == EntityNameUse.EXPRESSION
							? entityNameUse
							: EntityNameUse.PROJECTION;
		}
		else {
			actualTableGroup =
					tableGroup instanceof PluralTableGroup pluralTableGroup
							? pluralTableGroup.getElementTableGroup()
							: tableGroup;
			finalEntityNameUse =
					entityNameUse == EntityNameUse.EXPRESSION
						|| entityNameUse == EntityNameUse.PROJECTION
						|| contextAllowsTreatOrFilterEntityNameUse()
							? entityNameUse
							: EntityNameUse.EXPRESSION;
		}
		final var entityNameUses =
				tableGroupEntityNameUses.computeIfAbsent( actualTableGroup,
						group -> new HashMap<>( 1 ) );
		entityNameUses.compute( treatTargetTypeName,
				(s, existingUse) -> finalEntityNameUse.stronger( existingUse ) );

		if ( persister != null ) {
			// Resolve the table reference for all types which we register an entity name use for.
			// Also, force table group initialization for treats when needed to ensure correct cardinality
			final var useKind = finalEntityNameUse.getKind();
			if ( actualTableGroup.isInitialized()
					|| useKind == EntityNameUse.UseKind.TREAT
						&& actualTableGroup.canUseInnerJoins()
						&& !((EntityMappingType) actualTableGroup.getModelPart().getPartMappingType())
								.isTypeOrSuperType( persister ) ) {
				actualTableGroup.resolveTableReference( null, persister.getTableName() );
			}

			if ( projection ) {
				EntityMappingType superMappingType = persister;
				while ( (superMappingType = superMappingType.getSuperMappingType()) != null ) {
					entityNameUses.putIfAbsent( superMappingType.getEntityName(), EntityNameUse.PROJECTION );
					actualTableGroup.resolveTableReference( null,
							superMappingType.getEntityPersister().getTableName() );
				}
			}

			// If we encounter a treat or projection use, we also want register the use for all subtypes.
			// We do this here to not have to expand entity name uses during pruning later on
			if ( useKind == EntityNameUse.UseKind.TREAT ) {
				for ( var subType : persister.getSubMappingTypes() ) {
					entityNameUses.compute( subType.getEntityName(),
							(s, existingUse) -> finalEntityNameUse.stronger( existingUse ) );
				}
			}
			else if ( useKind == EntityNameUse.UseKind.PROJECTION ) {
				for ( var subType : persister.getSubMappingTypes() ) {
					entityNameUses.compute( subType.getEntityName(),
							(s, existingUse) -> finalEntityNameUse.stronger( existingUse ) );
				}
			}
		}
		// Else no need to do anything else for embeddables
	}

	private boolean contextAllowsTreatOrFilterEntityNameUse() {
		return switch ( getCurrentClauseStack().getCurrent() ) {
			// A TREAT or FILTER EntityNameUse is only allowed in these clauses,
			// but only if it's not in a nested context
			case SET, FROM, GROUP, HAVING, WHERE -> !inNestedContext;
			default -> false;
		};
	}

	protected void registerTypeUsage(DiscriminatorSqmPath<?> path) {
		registerTypeUsage( getFromClauseAccess().getTableGroup( path.getNavigablePath().getParent() ) );
	}

	protected void registerTypeUsage(TableGroup tableGroup) {
		// When we encounter a discriminator path i.e. a use of `type( alias )`
		// we have to resolve all subclass tables, otherwise we might get wrong results
		// It might be worth deferring this process to the pruning phase when we start to prune subclass joins in more cases
		// The biggest optimization that we currently don't do yet is capturing how this discriminator path is restricted
		// If we could infer a list of treated entity names from the restrictions,
		// we could intersect that with the tableGroupTreatUsages and thus eliminate subclass joins.
		// The hard part about this is inferring the list though, because we must respect the predicate transitivity
		// i.e. for `a = 1 or type(..) = ...` means nothing can be inferred,
		// but for `a = 1 and type(..) = A or type(..) = B` we can infer `A, B`
		// The OR junction allows to create a union of entity name lists of all sub-predicates
		// The AND junction allows to create an intersection of entity name lists of all sub-predicates
		if ( tableGroup.getModelPart().getPartMappingType() instanceof EntityMappingType mappingType ) {
			final var persister = mappingType.getEntityPersister();
			if ( persister.isPolymorphic() ) {
				final var discriminatorMapping = persister.getDiscriminatorMapping();
				if ( discriminatorMapping != null && !discriminatorMapping.hasPhysicalColumn() ) {
					final var currentClause = getCurrentClauseStack().getCurrent();
					if ( currentClause != Clause.WHERE && currentClause != Clause.HAVING ) {
						// Where and having clauses are handled specially with EntityNameUse.FILTER and pruning
						registerEntityNameUsage( tableGroup, EntityNameUse.PROJECTION, persister.getEntityName(), true );
					}
					else {
						final int subclassTableSpan = persister.getSubclassTableSpan();
						for ( int i = 0; i < subclassTableSpan; i++ ) {
							tableGroup.resolveTableReference( null, persister.getSubclassTableName( i ) );
						}
					}
				}
			}
		}
	}

	protected void pruneTableGroupJoins() {
		for ( var entry : tableGroupEntityNameUses.entrySet() ) {
			final var tableGroup = entry.getKey();
			if ( tableGroup.isInitialized() ) {
				final var entityNameUses = entry.getValue();
				final var modelPart = tableGroup.getModelPart();
				final var partMappingType =
						modelPart instanceof PluralAttributeMapping pluralAttributeMapping
								? pluralAttributeMapping.getElementDescriptor().getPartMappingType()
								: modelPart.getPartMappingType();
				if ( partMappingType instanceof EntityPersister entityPersister ) {
					entityPersister.pruneForSubclasses( tableGroup, entityNameUses );
				}
			}
		}
	}

	protected void consumeExplicitJoins(SqmFrom<?, ?> sqmFrom, TableGroup lhsTableGroup) {
//		if ( LOG.isTraceEnabled() ) {
//			LOG.tracef( "Visiting explicit joins for '%s'", sqmFrom.getNavigablePath() );
//		}
		for ( var sqmJoin : sqmFrom.getDeclaredJoins() ) {
			final TableGroup actualTableGroup = getActualTableGroup( lhsTableGroup, sqmJoin );
			registerPathAttributeEntityNameUsage( sqmJoin, actualTableGroup );
			consumeExplicitJoin( sqmJoin, actualTableGroup, actualTableGroup, true );
		}
		final var sqmTreats = sqmFrom.getSqmTreats();
		if ( !sqmTreats.isEmpty() ) {
			if ( !( getCurrentProcessingState() instanceof SqlAstQueryPartProcessingState queryPartProcessingState ) ) {
				// In a mutation, a treat in the restriction applies only where it occurs.
				// Still consume any explicit joins declared on the treated path.
				for ( var sqmTreat : sqmTreats ) {
					consumeExplicitJoins( sqmTreat, getActualTableGroup( lhsTableGroup, sqmTreat ) );
				}
				return;
			}
			queryPartProcessingState.registerTreatedFrom( sqmFrom );
			// If a SqmFrom is used anywhere even though treats exists,
			// the treats are context dependent and hence we need to downgrade TREAT entity uses to EXPRESSION.
			// Treat expressions will be protected via predicates or case when expressions,
			// but we may not filter rows based on the TREAT entity uses.
			if ( lhsTableGroup.hasRealJoins() ) {//|| sqmFrom instanceof SqmRoot<?> ) {
				queryPartProcessingState.registerFromUsage( sqmFrom, true );
			}
			for ( var sqmTreat : sqmTreats ) {
				final var actualTableGroup = getActualTableGroup( lhsTableGroup, sqmTreat );
				// We don't know the context yet in which a treat is used, so we have to register base treats and track the usage
				registerEntityNameUsage( actualTableGroup, EntityNameUse.BASE_TREAT,
						( (SqmTreatedPath<?, ?>) sqmTreat ).getTreatTarget().getTypeName() );
				consumeExplicitJoins( sqmTreat, actualTableGroup );
			}
		}
	}

	protected TableGroup consumeExplicitJoin(
			SqmJoin<?, ?> sqmJoin,
			TableGroup lhsTableGroup,
			TableGroup ownerTableGroup,
			boolean transitive) {
		if ( sqmJoin instanceof SqmAttributeJoin<?, ?> attributeJoin ) {
			return consumeAttributeJoin( attributeJoin, lhsTableGroup, ownerTableGroup, transitive );
		}
		else if ( sqmJoin instanceof SqmCrossJoin<?, ?> crossJoin ) {
			return consumeCrossJoin( crossJoin, lhsTableGroup, transitive );
		}
		else if ( sqmJoin instanceof SqmEntityJoin<?,?> entityJoin ) {
			return consumeEntityJoin( entityJoin, lhsTableGroup, transitive );
		}
		else if ( sqmJoin instanceof SqmDerivedJoin<?> derivedJoin ) {
			return consumeDerivedJoin( derivedJoin, lhsTableGroup, transitive );
		}
		else if ( sqmJoin instanceof SqmFunctionJoin<?> functionJoin ) {
			return consumeFunctionJoin( functionJoin, lhsTableGroup, transitive );
		}
		else if ( sqmJoin instanceof SqmCteJoin<?> cteJoin ) {
			return consumeCteJoin( cteJoin, lhsTableGroup, transitive );
		}
		else if ( sqmJoin instanceof SqmPluralPartJoin<?, ?> pluralPartJoin ) {
			return consumePluralPartJoin( pluralPartJoin, ownerTableGroup, transitive );
		}
		else {
			throw new InterpretationException( null, "Could not resolve SqmJoin [" + sqmJoin.getNavigablePath() + "] to TableGroupJoin" );
		}
	}

	private TableGroup getActualTableGroup(TableGroup lhsTableGroup, SqmPath<?> path) {
		// The actual table group in case of PluralTableGroups usually is the element table group,
		// but if the SqmPath is a SqmPluralPartJoin e.g. `join key(mapAlias) k`
		// or the SqmPath is a simple path for the key e.g. `select key(mapAlias)`,
		// then we want to return the PluralTableGroup instead
		if ( lhsTableGroup instanceof PluralTableGroup pluralTableGroup
				&& !( path instanceof SqmPluralPartJoin<?, ?> )
				&& CollectionPart.Nature.fromNameExact( path.getNavigablePath().getLocalName() ) == null ) {
			final var elementTableGroup = pluralTableGroup.getElementTableGroup();
			// The element table group could be null for basic collections
			if ( elementTableGroup != null ) {
				return elementTableGroup;
			}
		}
		return lhsTableGroup;
	}

	private TableGroup consumeAttributeJoin(
			SqmAttributeJoin<?, ?> sqmJoin,
			TableGroup lhsTableGroup,
			TableGroup ownerTableGroup,
			boolean transitive) {

		final var pathSource = sqmJoin.getReferencedPathSource();
		final var sqmJoinType = sqmJoin.getSqmJoinType();

		final var sqmJoinNavigablePath = sqmJoin.getNavigablePath();

		final var modelPart =
				ownerTableGroup.getModelPart()
						.findSubPart( pathSource.getPathName(),
								resolveExplicitTreatTarget( sqmJoin, this ) );

		final var sqmTreats = sqmJoin.getSqmTreats();
		final SqmPredicate joinPredicate;
		final SqmPredicate[] treatPredicates;
		final boolean discriminatedAssociationTreatJoin =
				isDiscriminatedAssociationTreatJoin( sqmJoin, sqmTreats, modelPart );
		final boolean hasPredicate;
		if ( !sqmTreats.isEmpty() ) {
			if ( sqmTreats.size() == 1 && !discriminatedAssociationTreatJoin ) {
				// If there is only a single treat, combine the predicates just as they are
				final var treatedAttributeJoin =
						(SqmTreatedAttributeJoin<?, ?, ?>)
								sqmTreats.get( 0 );
				joinPredicate = SqmCreationHelper.combinePredicates(
						sqmJoin.getJoinPredicate(),
						treatedAttributeJoin.getJoinPredicate()
				);
				treatPredicates = null;
				hasPredicate = joinPredicate != null;
			}
			else {
				// When there are multiple predicates, we have to apply type filters
				joinPredicate = sqmJoin.getJoinPredicate();
				treatPredicates = new SqmPredicate[sqmTreats.size()];
				boolean hasTreatPredicate = false;
				for ( int i = 0; i < sqmTreats.size(); i++ ) {
					final var treatedAttributeJoin =
							(SqmTreatedAttributeJoin<?, ?, ?>)
									sqmTreats.get( i );
					final var p = treatedAttributeJoin.getJoinPredicate();
					treatPredicates[i] = p;
					hasTreatPredicate = hasTreatPredicate || p != null;
				}
				hasPredicate = joinPredicate != null || hasTreatPredicate || discriminatedAssociationTreatJoin;
			}
		}
		else {
			joinPredicate = sqmJoin.getJoinPredicate();
			treatPredicates = null;
			hasPredicate = joinPredicate != null;
		}
		final var joinedTableGroupJoin =
				((TableGroupJoinProducer) modelPart)
						.createTableGroupJoin(
								sqmJoinNavigablePath,
								ownerTableGroup,
								sqmJoin.getExplicitAlias(),
								null,
								sqmJoinType.getCorrespondingSqlJoinType(),
								sqmJoin.isFetched(),
								hasPredicate,
								this
						);
		final var joinedTableGroup = joinedTableGroupJoin.getJoinedGroup();

		if ( pathSource instanceof PluralPersistentAttribute ) {
			assert modelPart instanceof PluralAttributeMapping;
			// a fetch join in a subquery fetches nothing, it's just a join,
			// so only a fetch join in the from clause of the query itself,
			// or of an operand of the query, fetches a collection
			if ( sqmJoin.isFetched() && currentClauseStack.depth() == 1 ) {
				containsCollectionFetches = true;
			}
		}
		else {
			// Since this is an explicit join, we force the initialization of a possible lazy table group
			// to retain the cardinality, but only if this is a non-trivial attribute join.
			// An entity key exported by a derived table may be null or refer to a missing
			// row, so an explicit inner join must still filter it even if only its key is read.
			if ( hasPredicate
					|| sqmJoinType == SqmJoinType.INNER && modelPart instanceof AnonymousTupleEntityValuedModelPart
					|| sqmJoinType != SqmJoinType.INNER && sqmJoinType != SqmJoinType.LEFT ) {
				joinedTableGroup.getPrimaryTableReference();
			}
		}

		final boolean correlatedPathJoin = sqmJoin.getLhs().isCorrelated() && !sqmJoin.findRoot().isCorrelated();
		final boolean crossJoin = correlatedPathJoin && sqmJoinType == SqmJoinType.INNER
				&& canMoveCorrelationToWhere( sqmJoin );
		if ( crossJoin ) {
			lhsTableGroup.addTableGroupJoin( new TableGroupJoin( sqmJoinNavigablePath, SqlAstJoinType.CROSS, joinedTableGroup ) );
		}
		else {
			lhsTableGroup.addTableGroupJoin( joinedTableGroupJoin );
		}

		if ( correlatedPathJoin && !crossJoin && getDialect() instanceof HSQLDialect ) {
			// HSQLDB 2.7.4 evaluates this subquery only once if its only outer reference is in ON.
			// Keep the foreign-key predicate in ON and expose the dependency in WHERE as well.
			joinedTableGroup.getPrimaryTableReference();
			final var foreignKeyPredicate = joinedTableGroupJoin.getPredicate();
			if ( foreignKeyPredicate != null ) {
				final var alwaysTrue = new CaseSearchedExpression( getBooleanType() );
				final var trueLiteral = new QueryLiteral<>( true, getBooleanType() );
				alwaysTrue.when( foreignKeyPredicate, trueLiteral );
				alwaysTrue.otherwise( trueLiteral );
				additionalRestrictions = combinePredicates( additionalRestrictions, new BooleanExpressionPredicate( alwaysTrue ) );
			}
		}

		registerSqmFromTableGroup( sqmJoin, joinedTableGroup );
		registerPluralTableGroupParts( joinedTableGroup );
		if ( sqmJoin.isFetched() ) {
			// A fetch is like a projection usage, so register that properly
			registerEntityNameProjectionUsage( sqmJoin, getActualTableGroup( joinedTableGroup, sqmJoin ) );
		}
		registerPathAttributeEntityNameUsage( sqmJoin, ownerTableGroup );
		if ( !sqmJoin.hasTreats()
				&& sqmJoin.getReferencedPathSource().getPathType()
						instanceof EntityDomainType<?> entityDomainType ) {
			final var elementTableGroup =
					joinedTableGroup instanceof PluralTableGroup pluralTableGroup
							? pluralTableGroup.getElementTableGroup()
							: joinedTableGroup;
			final var entityModelPart = (EntityValuedModelPart) elementTableGroup.getModelPart();
			final var entityDescriptor = entityModelPart.getEntityMappingType().getEntityPersister();
			if ( entityDescriptor.getSuperMappingType() != null ) {
				// This is a non-treated join with an entity which is an inheritance subtype,
				// register a TREAT entity name use to filter only the entities of the correct type.
				registerEntityNameUsage( elementTableGroup, EntityNameUse.TREAT,
						entityDomainType.getHibernateEntityName() );
			}
		}

		// Implicit joins in the predicate might alter the nested table group joins,
		// so defer determination of the join for predicate until after the predicate was visited
		final TableGroupJoin joinForPredicate;
		// add any additional join restrictions
		if ( hasPredicate ) {
			joinForPredicate = getJoinForPredicate(
					sqmJoin,
					sqmJoinNavigablePath,
					joinPredicate,
					treatPredicates,
					sqmTreats,
					discriminatedAssociationTreatJoin,
					joinedTableGroup,
					modelPart,
					joinedTableGroupJoin,
					sqmJoinType,
					lhsTableGroup instanceof CorrelatedTableGroup
			);
		}
		else {
			joinForPredicate = determineJoinForPredicateApply( joinedTableGroupJoin );
		}
		// Since joins on treated paths will never cause table pruning, we need to add a join condition for the treat
		if ( sqmJoin.getLhs() instanceof SqmTreatedPath<?, ?> treatedPath ) {
			final var treatTarget = treatedPath.getTreatTarget();
			if ( treatTarget.getPersistenceType() == ENTITY ) {
				joinForPredicate.applyPredicate(
						createTreatTypeRestriction(
								treatedPath.getWrappedPath(),
								(EntityDomainType<?>) treatTarget
						)
				);
			}
		}

		if ( crossJoin ) {
			// Initializing a to-one join produces its foreign-key predicate.
			joinedTableGroup.getPrimaryTableReference();
			additionalRestrictions = combinePredicates( additionalRestrictions, joinedTableGroupJoin.getPredicate() );
		}

		if ( transitive ) {
			consumeExplicitJoins( sqmJoin, joinedTableGroup );
		}
		return joinedTableGroup;
	}

	private static boolean canMoveCorrelationToWhere(SqmAttributeJoin<?, ?> join) {
		// A later RIGHT or FULL join can supply a null row for this whole join chain.
		// In that case its correlation must stay in ON.
		final var orderedJoins = join.findRoot().getOrderedJoins();
		if ( orderedJoins != null ) {
			for ( int i = orderedJoins.size() - 1; i >= 0; i-- ) {
				final var following = orderedJoins.get( i );
				if ( following == join ) {
					return true;
				}
				if ( following.getSqmJoinType() == SqmJoinType.RIGHT || following.getSqmJoinType() == SqmJoinType.FULL ) {
					break;
				}
			}
		}
		return false;
	}

	private TableGroupJoin getJoinForPredicate(
			SqmAttributeJoin<?, ?> sqmJoin,
			NavigablePath sqmJoinNavigablePath,
			SqmPredicate joinPredicate,
			SqmPredicate[] treatPredicates,
			List<? extends SqmTreatedFrom<?, ?, ?>> sqmTreats,
			boolean discriminatedAssociationTreatJoin,
			TableGroup joinedTableGroup,
			ModelPart modelPart,
			TableGroupJoin joinedTableGroupJoin,
			SqmJoinType sqmJoinType,
			boolean correlatedOwner) {
		if ( sqmJoin.isFetched() ) {
			QUERY_MESSAGE_LOGGER.debugf( "Join fetch [%s] is restricted", sqmJoinNavigablePath );
		}

		final var oldJoin = currentlyProcessingJoin;
		currentlyProcessingJoin = sqmJoin;
		Predicate predicate =
				joinPredicate == null
						? null
						: visitNestedTopLevelPredicate( joinPredicate );
		if ( treatPredicates != null ) {
			final var orPredicate = new Junction( Junction.Nature.DISJUNCTION );
			for ( int i = 0; i < treatPredicates.length; i++ ) {
				final var treatType = (EntityDomainType<?>) sqmTreats.get( i ).getTreatTarget();
				orPredicate.add( combinePredicates(
						discriminatedAssociationTreatJoin
								? createDiscriminatedAssociationTreatTypeRestriction( joinedTableGroup, modelPart, treatType )
								: createTreatTypeRestriction( sqmJoin, treatType ),
						treatPredicates[i] == null ? null : visitNestedTopLevelPredicate( treatPredicates[i] )
				) );
			}
			predicate = predicate != null ? combinePredicates( predicate, orPredicate ) : orPredicate;
		}
		final var joinForPredicate = determineJoinForPredicateApply( joinedTableGroupJoin );
		if ( discriminatedAssociationTreatJoin
				&& sqmJoinType == SqmJoinType.INNER
				&& (joinedTableGroup.isVirtual() || joinForPredicate.getJoinedGroup().isVirtual() ) ) {
			// Predicates on the virtual join itself are not rendered, so for inner joins
			// we can safely enforce the treat restriction as an equivalent query predicate.
			additionalRestrictions = combinePredicates( additionalRestrictions, predicate );
		}
		// The join became a root of the subquery, see applyJoinRestriction()
		else if ( correlatedOwner
				&& ( joinForPredicate == joinedTableGroupJoin
						|| !joinForPredicate.getJoinedGroup().isInitialized() ) ) {
			additionalRestrictions = combinePredicates( additionalRestrictions, predicate );
		}
		// If translating the join predicate didn't initialize the table group,
		// we can safely apply it on the collection table group instead
		else if ( joinForPredicate.getJoinedGroup().isInitialized() ) {
			joinForPredicate.applyPredicate( predicate );
		}
		else {
			joinedTableGroupJoin.applyPredicate( predicate );
		}
		currentlyProcessingJoin = oldJoin;
		return joinForPredicate;
	}

	private static boolean isDiscriminatedAssociationTreatJoin(
			SqmAttributeJoin<?, ?> sqmJoin, List<? extends SqmTreatedFrom<?, ?, ?>> sqmTreats, ModelPart modelPart) {
		return !sqmTreats.isEmpty()
			&& ( modelPart instanceof DiscriminatedAssociationModelPart
				|| modelPart instanceof PluralAttributeMapping pluralAttributeMapping
						&& pluralAttributeMapping.getElementDescriptor() instanceof DiscriminatedAssociationModelPart
				|| sqmJoin.getNodeType() instanceof AnyMappingDomainType<?> );
	}

	/**
	 * Apply a restriction to the given join of the given table group.
	 * <p>
	 * A join of a correlated table group is added to the subquery as a root, and
	 * the predicate it has at that point is consumed, so that a predicate applied
	 * to the join afterwards would be lost. Such a join is always an inner join,
	 * so the subquery is restricted instead.
	 */
	private void applyJoinRestriction(TableGroup lhsTableGroup, TableGroupJoin tableGroupJoin, Predicate predicate) {
		if ( lhsTableGroup instanceof CorrelatedTableGroup ) {
			additionalRestrictions = combinePredicates( additionalRestrictions, predicate );
		}
		else {
			tableGroupJoin.applyPredicate( predicate );
		}
	}

	private TableGroup createEntityRoot(
			EntityPersister descriptor, SqmFrom<?, ?> from,
			Consumer<Predicate> additional, Consumer<Predicate> restrictions) {
		final var tableGroup = descriptor.createRootTableGroup(
				true, from.getNavigablePath(), from.getExplicitAlias(), null,
				() -> additional, this );
		descriptor.applyBaseRestrictions( restrictions, tableGroup,
				true, getLoadQueryInfluencers().getEnabledFilters(), false, null, this );
		return tableGroup;
	}

	private TableGroup consumeCrossJoin(SqmCrossJoin<?, ?> sqmJoin, TableGroup lhsTableGroup, boolean transitive) {
		// A later outer join may preserve rows even when this operand has no match.
		final var restrictions = new PredicateCollector();
		final var tableGroup = createEntityRoot( resolveEntityPersister( sqmJoin.getReferencedPathSource() ),
				sqmJoin, restrictions, restrictions );
		final var tableGroupJoin = new TableGroupJoin(
				sqmJoin.getNavigablePath(),
				restrictions.getPredicate() == null ? SqlAstJoinType.CROSS : SqlAstJoinType.INNER,
				tableGroup,
				restrictions.getPredicate()
		);
		lhsTableGroup.addTableGroupJoin( tableGroupJoin );
		registerSqmFromTableGroup( sqmJoin, tableGroup );
		if ( transitive ) {
			consumeExplicitJoins( sqmJoin, tableGroupJoin.getJoinedGroup() );
		}
		return tableGroup;
	}

	private TableGroup consumeEntityJoin(SqmEntityJoin<?,?> sqmJoin, TableGroup lhsTableGroup, boolean transitive) {
		final var entityDescriptor = resolveEntityPersister( sqmJoin.getReferencedPathSource() );
		final var loadQueryInfluencers = getLoadQueryInfluencers();
		final var correspondingSqlJoinType = sqmJoin.getSqmJoinType().getCorrespondingSqlJoinType();
		final var tableGroup = entityDescriptor.createRootTableGroup(
				correspondingSqlJoinType == SqlAstJoinType.INNER
					|| correspondingSqlJoinType == SqlAstJoinType.CROSS,
				sqmJoin.getNavigablePath(),
				sqmJoin.getExplicitAlias(),
				null,
				() -> p -> {},
				this
		);
		registerSqmFromTableGroup( sqmJoin, tableGroup );

		if ( entityDescriptor.isInherited() && !sqmJoin.hasTreats() ) {
			// Register new treat to apply the discriminator condition to the table reference itself, see #pruneTableGroupJoins
			registerEntityNameUsage( tableGroup, EntityNameUse.TREAT, entityDescriptor.getEntityName() );
		}

		final var tableGroupJoin = new TableGroupJoin(
				sqmJoin.getNavigablePath(),
				correspondingSqlJoinType,
				tableGroup
		);
		// The auxiliary mapping applies its restriction to the join itself, so apply it
		// before the join is registered, see applyJoinRestriction()
		final var auxiliaryMapping = entityDescriptor.getAuxiliaryMapping();
		if ( auxiliaryMapping != null ) {
			auxiliaryMapping.applyPredicate( tableGroupJoin, getSqlAliasBaseGenerator(), loadQueryInfluencers );
		}
		lhsTableGroup.addTableGroupJoin( tableGroupJoin );

		entityDescriptor.applyBaseRestrictions(
				predicate -> applyJoinRestriction( lhsTableGroup, tableGroupJoin, predicate ),
				tableGroup,
				true,
				loadQueryInfluencers.getEnabledFilters(),
				false,
				null,
				this
		);

		final var joinPredicate = sqmJoin.getJoinPredicate();
		if ( joinPredicate != null ) {
			final var oldJoin = currentlyProcessingJoin;
			currentlyProcessingJoin = sqmJoin;
			applyJoinRestriction( lhsTableGroup, tableGroupJoin, visitNestedTopLevelPredicate( joinPredicate ) );
			currentlyProcessingJoin = oldJoin;
		}
		else if ( correspondingSqlJoinType != SqlAstJoinType.CROSS ) {
			// TODO: should probably be a SyntaxException
			throw new SemanticException( "Entity join did not specify a join condition [" + sqmJoin + "]"
					+ " (specify a join condition with 'on' or use 'cross join')", (String) null );
		}

		if ( transitive ) {
			consumeExplicitJoins( sqmJoin, tableGroupJoin.getJoinedGroup() );
		}
		return tableGroup;
	}

	private TableGroup consumeDerivedJoin(SqmDerivedJoin<?> sqmJoin, TableGroup parentTableGroup, boolean transitive) {
		if ( !sqmJoin.isLateral() ) {
			// Temporarily push an empty FromClauseIndex to disallow access to aliases from the top query
			// Only lateral subqueries are allowed to see the aliases
			fromClauseIndexStack.push( new FromClauseIndex( null ) );
		}
		final var statement = (SelectStatement) visitWithRequiredResult( sqmJoin.getQueryPart() );
		if ( !sqmJoin.isLateral() ) {
			fromClauseIndexStack.pop();
		}
		final var tupleType = (AnonymousTupleType<?>) sqmJoin.getNodeType();
		final var tableGroupProducer = tupleType.resolveTableGroupProducer(
				sqmJoin.getExplicitAlias(),
				statement.getQueryPart().getFirstQuerySpec().getSelectClause().getSqlSelections(),
				lastPoppedFromClauseIndex
		);
		final var sqlAliasBase =
				getSqlAliasBaseGenerator()
						.createSqlAliasBase( sqmJoin.getExplicitAlias() == null
								? "derived"
								: sqmJoin.getExplicitAlias() );
		final String identifierVariable = sqlAliasBase.generateNewAlias();
		final var columnNames = tableGroupProducer.getColumnNames();
		if ( sqmJoin.isLateral() && !getDialect().getSubquerySupport().supports( LATERAL )
				&& statement.getQueryPart() instanceof QuerySpec query && query.hasOffsetOrFetchClause() ) {
			addLateralRowIdentifier( query, columnNames );
		}
		final var queryPartTableGroup = new QueryPartTableGroup(
				sqmJoin.getNavigablePath(),
				tableGroupProducer,
				statement,
				identifierVariable,
				columnNames,
				tableGroupProducer.getCompatibleTableExpressions(),
				sqmJoin.isLateral(),
				false,
				getSessionFactory()
		);
		getFromClauseIndex().register( sqmJoin, queryPartTableGroup );

		final var tableGroupJoin = new TableGroupJoin(
				queryPartTableGroup.getNavigablePath(),
				sqmJoin.getSqmJoinType().getCorrespondingSqlJoinType(),
				queryPartTableGroup
		);
		parentTableGroup.addTableGroupJoin( tableGroupJoin );

		// add any additional join restrictions
		if ( sqmJoin.getJoinPredicate() != null ) {
			final var oldJoin = currentlyProcessingJoin;
			currentlyProcessingJoin = sqmJoin;
			applyJoinRestriction( parentTableGroup, tableGroupJoin,
					visitNestedTopLevelPredicate( sqmJoin.getJoinPredicate() ) );
			currentlyProcessingJoin = oldJoin;
		}

		if ( transitive ) {
			consumeExplicitJoins( sqmJoin, queryPartTableGroup );
		}
		return queryPartTableGroup;
	}

	// Lateral emulation matches candidates against the limited subquery by projected values.
	// Include the key in both projections after resolving the public tuple, so equal values
	// from different rows don't all match the same selected row.
	private static void addLateralRowIdentifier(QuerySpec query, List<String> columnNames) {
		final var roots = query.getFromClause().getRoots();
		if ( query.getSelectClause().isDistinct() || roots.size() != 1
				|| !query.getGroupByClauseExpressions().isEmpty() || query.getHavingClauseRestrictions() != null ) {
			return;
		}
		final var root = roots.get( 0 );
		if ( !( root.getModelPart() instanceof EntityMappingType entity ) || root.hasRealJoins() ) {
			return;
		}
		final var selections = query.getSelectClause().getSqlSelections();
		entity.getIdentifierMapping().forEachSelectable( (index, selectable) -> {
			final var table = root.resolveTableReference( selectable.getContainingTableExpression() );
			final var column = new ColumnReference( table, selectable );
			if ( selections.stream()
					.noneMatch( selection -> column.equals( selection.getExpression().getColumnReference() ) ) ) {
				selections.add( new SqlSelectionImpl( selections.size(), column ) );
				columnNames.add( "row_id_" + index );
			}
		} );
	}

	private TableGroup consumeFunctionJoin(SqmFunctionJoin<?> sqmJoin, TableGroup parentTableGroup, boolean transitive) {
		final var correspondingSqlJoinType = sqmJoin.getSqmJoinType().getCorrespondingSqlJoinType();
		final var tableGroup = createFunctionTableGroup(
				sqmJoin.getFunction(),
				sqmJoin.getNavigablePath(),
				sqmJoin.getExplicitAlias(),
				sqmJoin.isLateral(),
				correspondingSqlJoinType == SqlAstJoinType.INNER
					|| correspondingSqlJoinType == SqlAstJoinType.CROSS,
				sqmJoin.getReusablePath( CollectionPart.Nature.INDEX.getName() ) != null
		);
		getFromClauseIndex().register( sqmJoin, tableGroup );

		final var tableGroupJoin = new TableGroupJoin(
				tableGroup.getNavigablePath(),
				correspondingSqlJoinType,
				tableGroup
		);
		parentTableGroup.addTableGroupJoin( tableGroupJoin );

		// add any additional join restrictions
		final var joinPredicate = sqmJoin.getJoinPredicate();
		if ( joinPredicate != null ) {
			final var oldJoin = currentlyProcessingJoin;
			currentlyProcessingJoin = sqmJoin;
			applyJoinRestriction( parentTableGroup, tableGroupJoin, visitNestedTopLevelPredicate( joinPredicate ) );
			currentlyProcessingJoin = oldJoin;
		}

		if ( transitive ) {
			consumeExplicitJoins( sqmJoin, tableGroup );
		}
		return tableGroup;
	}

	private TableGroup consumeCteJoin(SqmCteJoin<?> sqmJoin, TableGroup parentTableGroup, boolean transitive) {
		final var correspondingSqlJoinType = sqmJoin.getSqmJoinType().getCorrespondingSqlJoinType();
		final var tableGroup = createCteTableGroup(
				getCteName( sqmJoin.getCte().getCteTable() ),
				sqmJoin.getNavigablePath(),
				sqmJoin.getExplicitAlias(),
				correspondingSqlJoinType == SqlAstJoinType.INNER
					|| correspondingSqlJoinType == SqlAstJoinType.CROSS
		);
		getFromClauseIndex().register( sqmJoin, tableGroup );

		final var tableGroupJoin = new TableGroupJoin(
				tableGroup.getNavigablePath(),
				correspondingSqlJoinType,
				tableGroup
		);
		parentTableGroup.addTableGroupJoin( tableGroupJoin );

		// add any additional join restrictions
		if ( sqmJoin.getJoinPredicate() != null ) {
			final var oldJoin = currentlyProcessingJoin;
			currentlyProcessingJoin = sqmJoin;
			applyJoinRestriction( parentTableGroup, tableGroupJoin,
					visitNestedTopLevelPredicate( sqmJoin.getJoinPredicate() ) );
			currentlyProcessingJoin = oldJoin;
		}

		if ( transitive ) {
			consumeExplicitJoins( sqmJoin, tableGroup );
		}
		return tableGroup;
	}

	private TableGroup consumePluralPartJoin(SqmPluralPartJoin<?, ?> sqmJoin, TableGroup lhsTableGroup, boolean transitive) {
		final var pluralTableGroup = (PluralTableGroup) lhsTableGroup;
		final var tableGroup = getPluralPartTableGroup( pluralTableGroup, sqmJoin.getReferencedPathSource() );
		getFromClauseIndex().register( sqmJoin, tableGroup );

		assert sqmJoin.getJoinPredicate() == null;
		if ( transitive ) {
			consumeExplicitJoins( sqmJoin, tableGroup );
		}
		return tableGroup;
	}

	private TableGroup getPluralPartTableGroup(PluralTableGroup pluralTableGroup, SqmPathSource<?> pathSource) {
		final var nature = CollectionPart.Nature.fromNameExact( pathSource.getPathName() );
		if ( nature != null ) {
			switch ( nature ) {
				case INDEX:
					return pluralTableGroup.getIndexTableGroup();
				case ELEMENT:
					return pluralTableGroup.getElementTableGroup();
			}
		}
		throw new UnsupportedOperationException( "Unsupported plural part join nature: " + nature );
	}

	private <X> X prepareReusablePath(SqmPath<?> sqmPath, Supplier<X> supplier) {
		return prepareReusablePath( sqmPath, fromClauseIndexStack.getCurrent(), supplier, false );
	}

	private <X> X prepareReusablePath(
			SqmPath<?> sqmPath,
			FromClauseIndex fromClauseIndex,
			Supplier<X> supplier,
			boolean allowLeftJoins) {
		final Consumer<TableGroup> implicitJoinChecker = tg -> {};
//		if ( getCurrentClauseStack().getCurrent() != Clause.SET_EXPRESSION ) {
//			implicitJoinChecker = tg -> {};
//		}
//		else {
//			implicitJoinChecker = BaseSqmToSqlAstConverter::verifyManipulationImplicitJoin;
//		}
		prepareReusablePath( fromClauseIndex, sqmPath, implicitJoinChecker );

		// Create the table group for every path that can potentially require one,
		// as some paths require joining the target table i.e. inverse one-to-one
		// Note that this will not necessarily create joins immediately, as table groups are lazy
		if ( sqmPath instanceof SqmEntityValuedSimplePath<?>
				|| sqmPath instanceof SqmEmbeddedValuedSimplePath<?>
				|| sqmPath instanceof SqmAnyValuedSimplePath<?> ) {
			final var existingTableGroup =
					fromClauseIndex.findTableGroupForGetOrCreate( sqmPath.getNavigablePath(), allowLeftJoins );
			if ( existingTableGroup == null ) {
				final var createdTableGroup = createTableGroup(
						getActualTableGroup(
							fromClauseIndex.getTableGroup( sqmPath.getLhs().getNavigablePath() ),
							sqmPath
						),
						sqmPath,
						allowLeftJoins
				);
				if ( createdTableGroup != null && sqmPath instanceof SqmTreatedPath<?, ?> ) {
					fromClauseIndex.register( sqmPath, createdTableGroup );
				}
			}
		}
		final var result = supplier.get();
		validateImplicitCollectionJoins( sqmPath, fromClauseIndex );
		return result;
	}

	private void validateImplicitCollectionJoins(SqmPath<?> path, FromClauseIndex fromClauseIndex) {
		if ( !containsCollectionFetches ) {
			return;
		}
		final var fetch = SqmCollectionFetchValidator.findCollectionFetch( path );
		if ( fetch == null
				|| fromClauseIndex.findTableGroupOnCurrentFromClause( fetch.getNavigablePath() ) == null ) {
			// A join in a subquery does not discard rows of an outer collection fetch.
			return;
		}
		for ( var current = path; current != null && !( current instanceof SqmFrom<?, ?> ); current = current.getLhs() ) {
			final var tableGroup = fromClauseIndex.findTableGroup( current.getNavigablePath() );
			final var lhs = current.getLhs();
			if ( tableGroup != null && tableGroup.isInitialized() && !tableGroup.isVirtual() && lhs != null ) {
				final var parent = getActualTableGroup(
						fromClauseIndex.findTableGroup( lhs.getNavigablePath() ),
						current
				);
				final var join = parent == null ? null : parent.findTableGroupJoin( tableGroup );
				if ( join != null && join.getJoinType() == SqlAstJoinType.INNER ) {
					SqmCollectionFetchValidator.validatePath( current, "an implicit inner join" );
				}
			}
		}
	}

	private TableGroup prepareReusablePath(
			FromClauseIndex fromClauseIndex,
			JpaPath<?> path,
			Consumer<TableGroup> implicitJoinChecker) {
		final var sqmPath = (SqmPath<?>) path;
		final SqmPath<?> parentPath;
		final boolean treated;
		if ( sqmPath instanceof SqmTreatedPath<?, ?> treatedPath ) {
			parentPath = treatedPath.getWrappedPath();
			treated = true;
		}
		else {
			parentPath = sqmPath.getLhs();
			treated = false;
		}
		if ( parentPath == null ) {
			return sqmPath instanceof SqmFunctionPath<?> functionPath
				&& functionPath.getReferencedPathSource() instanceof CompositeSqmPathSource<?>
					? (TableGroup) visitFunctionPath( functionPath )
					: null;
		}
		final var parentTableGroup = getActualTableGroup(
				fromClauseIndex.findTableGroupForGetOrCreate( parentPath.getNavigablePath() ),
				sqmPath
		);
		if ( parentTableGroup == null ) {
			final var createdParentTableGroup =
					prepareReusablePath( fromClauseIndex, parentPath, implicitJoinChecker );
			if ( createdParentTableGroup == null ) {
				throw new SqlTreeCreationException( "Could not locate TableGroup - " + parentPath.getNavigablePath() );
			}
			final TableGroup newTableGroup;
			if ( parentPath instanceof SqmTreatedPath<?, ?> ) {
				fromClauseIndex.register( parentPath, createdParentTableGroup );
				newTableGroup = createdParentTableGroup;
			}
			else if ( createdParentTableGroup instanceof PluralTableGroup pluralTableGroup ) {
				final var nature = CollectionPart.Nature.fromName( parentPath.getNavigablePath().getLocalName() );
				assert nature != null;
				newTableGroup = pluralTableGroup.getTableGroup( nature );
			}
			else {
				newTableGroup = getActualTableGroup(
						createTableGroup( createdParentTableGroup, parentPath, false ),
						sqmPath
				);
			}
			if ( newTableGroup != null ) {
				implicitJoinChecker.accept( newTableGroup );
				registerPathAttributeEntityNameUsage( sqmPath, newTableGroup );
				if ( treated ) {
					fromClauseIndex.register( sqmPath, newTableGroup );
				}
			}
			return newTableGroup;
		}
		else if ( treated ) {
			fromClauseIndex.register( sqmPath, parentTableGroup );
		}

		upgradeToInnerJoinIfNeeded( parentTableGroup, sqmPath, parentPath, fromClauseIndex );

		registerPathAttributeEntityNameUsage( sqmPath, parentTableGroup );

		return parentTableGroup;
	}

	private void upgradeToInnerJoinIfNeeded(
			TableGroup parentTableGroup,
			SqmPath<?> sqmPath,
			SqmPath<?> parentPath,
			FromClauseIndex fromClauseIndex) {
		if ( getCurrentClauseStack().getCurrent() != Clause.SELECT
				&& parentPath instanceof SqmSimplePath<?>
				&& CollectionPart.Nature.fromName( parentPath.getNavigablePath().getLocalName() ) == null
				&& parentPath.getParentPath() != null
				&& parentTableGroup.getModelPart() instanceof ToOneAttributeMapping toOneAttributeMapping ) {
			// we need to handle the case of an implicit path involving a to-one
			// association that path has been previously joined using left.
			// typically, this indicates that the to-one is being
			// fetched - the fetch would use a left-join.  however, since the path is
			// used outside the select-clause also, we need to force the join to be inner
			final String partName = sqmPath.getResolvedModel().getPathName();
			if ( !toOneAttributeMapping.isFkOptimizationAllowed()
					|| !( toOneAttributeMapping.findSubPart( partName ) instanceof ValuedModelPart pathPart )
					|| !toOneAttributeMapping.getForeignKeyDescriptor().isKeyPart( pathPart ) ) {
				final NavigablePath parentParentPath = parentPath.getParentPath().getNavigablePath();
				final TableGroup parentParentTableGroup = fromClauseIndex.findTableGroup( parentParentPath );
				final TableGroupJoin tableGroupJoin = parentParentTableGroup.findTableGroupJoin( parentTableGroup );
				// We might get null here if the parentParentTableGroup is correlated and tableGroup is from the outer query
				// In this case, we don't want to override the join type, though it is debatable if it's ok to reuse a join in this case
				if ( tableGroupJoin != null ) {
					tableGroupJoin.setJoinType( SqlAstJoinType.INNER );
				}
			}
		}
	}

	private void prepareForSelection(SqmPath<?> selectionPath) {
		if ( selectionPath instanceof SqmFkExpression<?> ) {
			// visitFkExpression prepares the owner. Joining the association here would
			// discard rows whose target is missing or hidden by a restriction.
			return;
		}
		// Don't create joins for plural part paths as that will be handled through a
		// cardinality-preserving mechanism in visitIndexAggregateFunction/visitElementAggregateFunction
		final var path =
				selectionPath instanceof AbstractSqmSpecificPluralPartPath<?>
						? selectionPath.getLhs().getLhs()
						: selectionPath;
		final var lhs = path.getLhs();
		if ( path instanceof SqmPluralValuedSimplePath<?> ) {
			prepareReusablePath( lhs, () -> null );
			registerEntityNameProjectionUsage( lhs,
					getFromClauseIndex().findTableGroup( lhs.getNavigablePath() ) );
		}
		else {
			final var fromClauseIndex = getFromClauseIndex();
			final var tableGroup = fromClauseIndex.findTableGroupForGetOrCreate( path.getNavigablePath() );
			if ( tableGroup == null ) {
				prepareReusablePath( path, () -> null );
				if ( lhs != null
					&& !(path instanceof SqmEntityValuedSimplePath<?>
							|| path instanceof SqmEmbeddedValuedSimplePath<?>
							|| path instanceof SqmAnyValuedSimplePath<?>
							|| path instanceof SqmTreatedPath<?, ?>) ) {
					// Since this is a selection, we must create a table group for the path as a DomainResult will be created
					// But only create it for paths that are not handled by #prepareReusablePath anyway
					final var createdTableGroup = createTableGroup(
							getActualTableGroup( fromClauseIndex.getTableGroup( lhs.getNavigablePath() ), path ),
							path,
							false
					);
					if ( createdTableGroup != null ) {
						registerEntityNameProjectionUsage( path, createdTableGroup );
					}
				}
				else {
					registerEntityNameProjectionUsage( path,
							fromClauseIndex.findTableGroup( path.getNavigablePath() ) );
				}
			}
			else {
				registerEntityNameProjectionUsage( path, tableGroup );
				if ( path instanceof SqmSimplePath<?>
						&& CollectionPart.Nature.fromName( path.getNavigablePath().getLocalName() ) == null ) {
					// If a table group for a selection already exists, we must make sure that the join type is INNER
					fromClauseIndex.findTableGroup( path.getNavigablePath().getParent() )
							.findTableGroupJoin( tableGroup )
							.setJoinType( SqlAstJoinType.INNER );
				}
			}
		}
	}

	private TableGroup createTableGroup(TableGroup parentTableGroup, SqmPath<?> joinedPath, boolean allowLeftJoins) {
		final var lhsPath = joinedPath.getLhs();
		final var fromClauseIndex = getFromClauseIndex();
		final var subPart = parentTableGroup.getModelPart().findSubPart(
				joinedPath.getReferencedPathSource().getPathName(),
				lhsPath instanceof SqmTreatedPath<?, ?> treatedPath && treatedPath.getTreatTarget().getPersistenceType() == ENTITY
						? resolveEntityPersister( (EntityDomainType<?>) treatedPath.getTreatTarget() )
						: null
		);

		final TableGroup tableGroup;
		if ( subPart instanceof TableGroupJoinProducer joinProducer ) {
			if ( fromClauseIndex.findTableGroupOnCurrentFromClause( parentTableGroup.getNavigablePath() ) == null
					&& !isRecursiveCte( parentTableGroup ) ) {
				final var queryNodeProcessingState = currentQueryNodeProcessingState();
				// The parent table group is on a parent query, so we need a root table group
				tableGroup = joinProducer.createRootTableGroupJoin(
						joinedPath.getNavigablePath(),
						parentTableGroup,
						null,
						null,
						null,
						false,
						queryNodeProcessingState::applyPredicate,
						this
				);
				queryNodeProcessingState.getFromClause().addRoot( tableGroup );
			}
			else {
				final boolean mayLackTarget = mayLackTarget( joinProducer );
				final var compatibleLeftJoin =
						mayLackTarget
								? parentTableGroup.findCompatibleJoin( joinProducer, SqlAstJoinType.LEFT )
								: null;
				final var sqlAstJoinType = mayLackTarget ? SqlAstJoinType.LEFT : null;
				final var compatibleTableGroup =
						compatibleLeftJoin != null
								? compatibleLeftJoin.getJoinedGroup()
								: joinProducer instanceof PluralAttributeMapping
										? null
										: parentTableGroup.findCompatibleJoinedGroup( joinProducer, SqlAstJoinType.INNER );
				if ( compatibleTableGroup == null ) {
					final var tableGroupJoin = joinProducer.createTableGroupJoin(
							joinedPath.getNavigablePath(),
							parentTableGroup,
							null,
							null,
							allowLeftJoins && parentTableGroup.canUseLeftJoins() ? sqlAstJoinType : null,
							false,
							false,
							this
					);
					// Implicit joins in the ON clause need to be added as nested table group joins
					final boolean nested = currentlyProcessingJoin != null;
					if ( nested ) {
						parentTableGroup.addNestedTableGroupJoin( tableGroupJoin );
					}
					else {
						parentTableGroup.addTableGroupJoin( tableGroupJoin );
					}
					tableGroup = tableGroupJoin.getJoinedGroup();
					if ( tableGroup instanceof PluralTableGroup pluralTableGroup ) {
						implicitCollectionJoins.add( pluralTableGroup );
					}
				}
				else {
					tableGroup = compatibleTableGroup;
					// Also register the table group under its original navigable path, which possibly contains an alias
					// This is important, as otherwise we might create new joins in subqueries which are unnecessary
					fromClauseIndex.registerTableGroup( tableGroup.getNavigablePath(), tableGroup );
					// Upgrade the join type to inner if the context doesn't allow left joins
					if ( compatibleLeftJoin != null && !allowLeftJoins ) {
						compatibleLeftJoin.setJoinType( SqlAstJoinType.INNER );
					}
				}
			}

			fromClauseIndex.register( joinedPath, tableGroup );
			registerPluralTableGroupParts( joinedPath.getNavigablePath(), tableGroup );
		}
		else {
			tableGroup = null;
		}
		return tableGroup;
	}

	/**
	 * Whether a to-one may have a foreign key with no visible target row, so that
	 * a null check on the association needs a left join to the target table.
	 */
	private boolean mayLackTarget(TableGroupJoinProducer joinProducer) {
		if ( joinProducer instanceof ToOneAttributeMapping toOne ) {
			return toOne.hasNotFoundAction() || toOne.hasWhereRestrictions()
				// ToOne( mappedBy = "..." ) always has a referenced property name and is the target side
				|| toOne.getReferencedPropertyName() != null && toOne.getSideNature() == ForeignKeyDescriptor.Nature.TARGET
				// A target hidden by a changeset or load-by-key filter is treated like a missing target
				|| hasRestrictedTarget( toOne, this );
		}
		return false;
	}

	private boolean isRecursiveCte(TableGroup tableGroup) {
		return tableGroup instanceof CteTableGroup cteTableGroup
			&& cteContainer.getCteStatement( cteTableGroup.getPrimaryTableReference().getTableId() ).isRecursive();
	}

	private void registerPluralTableGroupParts(TableGroup tableGroup) {
		registerPluralTableGroupParts( null, tableGroup );
	}

	private void registerPluralTableGroupParts(NavigablePath navigablePath, TableGroup tableGroup) {
		if ( tableGroup instanceof PluralTableGroup pluralTableGroup ) {
			final var elementTableGroup = pluralTableGroup.getElementTableGroup();
			if ( elementTableGroup != null ) {
				getFromClauseAccess().registerTableGroup(
						navigablePath == null || navigablePath == tableGroup.getNavigablePath()
								? elementTableGroup.getNavigablePath()
								: navigablePath.append( CollectionPart.Nature.ELEMENT.getName() ),
						elementTableGroup
				);
			}
			if ( pluralTableGroup.getIndexTableGroup() != null ) {
				getFromClauseAccess().registerTableGroup(
						navigablePath == null || navigablePath == tableGroup.getNavigablePath()
								? pluralTableGroup.getIndexTableGroup().getNavigablePath()
								: navigablePath.append( CollectionPart.Nature.INDEX.getName() ),
						pluralTableGroup.getIndexTableGroup()
				);
			}
		}
	}

	/// The path of the join which fetches a collection with the given path, when
	/// an entity graph or fetch profile fetches the collection. Like a fetch join,
	/// the join has a path of its own. The path of the collection is the path of
	/// an implicit join of the collection, which is a join of the rows of the query.
	private static NavigablePath collectionFetchPath(NavigablePath collectionPath) {
		return collectionPath.getRealParent().append( collectionPath.getLocalName(), COLLECTION_FETCH_ALIAS );
	}

	@Override
	public @Nullable SqlAstJoinType getCurrentlyProcessingJoinType() {
		return currentlyProcessingJoin == null
				? null
				: currentlyProcessingJoin.getSqmJoinType().getCorrespondingSqlJoinType();
	}

	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// SqmPath handling
	//		- Note that SqmFrom references defined in the FROM-clause are already
	//			handled during `#visitFromClause`

	@Override
	public Expression visitRootPath(SqmRoot<?> sqmRoot) {
		final var resolved = getFromClauseAccess().findTableGroup( sqmRoot.getNavigablePath() );
		if ( resolved != null ) {
//			LOG.tracef( "SqmRoot [%s] resolved to existing TableGroup [%s]", sqmRoot, resolved );
			return visitTableGroup( resolved, sqmRoot );
		}

		throw new InterpretationException( null, "SqmRoot not yet resolved to TableGroup" );
	}

	@Override
	public Object visitRootDerived(SqmDerivedRoot<?> sqmRoot) {
		final var resolved = getFromClauseAccess().findTableGroup( sqmRoot.getNavigablePath() );
		if ( resolved != null ) {
//			LOG.tracef( "SqmDerivedRoot [%s] resolved to existing TableGroup [%s]", sqmRoot, resolved );
			return visitTableGroup( resolved, sqmRoot );
		}

		throw new InterpretationException( null, "SqmDerivedRoot not yet resolved to TableGroup" );
	}

	@Override
	public Object visitRootFunction(SqmFunctionRoot<?> sqmRoot) {
		final var resolved = getFromClauseAccess().findTableGroup( sqmRoot.getNavigablePath() );
		if ( resolved != null ) {
//			LOG.tracef( "SqmFunctionRoot [%s] resolved to existing TableGroup [%s]", sqmRoot, resolved );
			return visitTableGroup( resolved, sqmRoot );
		}

		throw new InterpretationException( null, "SqmFunctionRoot not yet resolved to TableGroup" );
	}

	@Override
	public Object visitRootCte(SqmCteRoot<?> sqmRoot) {
		final var resolved = getFromClauseAccess().findTableGroup( sqmRoot.getNavigablePath() );
		if ( resolved != null ) {
//			LOG.tracef( "SqmCteRoot [%s] resolved to existing TableGroup [%s]", sqmRoot, resolved );
			return visitTableGroup( resolved, sqmRoot );
		}

		throw new InterpretationException( null, "SqmCteRoot not yet resolved to TableGroup" );
	}

	@Override
	public Expression visitQualifiedAttributeJoin(SqmAttributeJoin<?, ?> sqmJoin) {
		final var existing = getFromClauseAccess().findTableGroup( sqmJoin.getNavigablePath() );
		if ( existing != null ) {
//			LOG.tracef( "SqmAttributeJoin [%s] resolved to existing TableGroup [%s]", sqmJoin, existing );
			return visitTableGroup( existing, sqmJoin );
		}

		throw new InterpretationException( null, "SqmAttributeJoin not yet resolved to TableGroup" );
	}

	@Override
	public Expression visitQualifiedDerivedJoin(SqmDerivedJoin<?> sqmJoin) {
		final var existing = getFromClauseAccess().findTableGroup( sqmJoin.getNavigablePath() );
		if ( existing != null ) {
//			LOG.tracef( "SqmDerivedJoin [%s] resolved to existing TableGroup [%s]", sqmJoin, existing );
			return visitTableGroup( existing, sqmJoin );
		}

		throw new InterpretationException( null, "SqmDerivedJoin not yet resolved to TableGroup" );
	}

	@Override
	public Object visitQualifiedFunctionJoin(SqmFunctionJoin<?> sqmJoin) {
		final var existing = getFromClauseAccess().findTableGroup( sqmJoin.getNavigablePath() );
		if ( existing != null ) {
//			LOG.tracef( "SqmFunctionJoin [%s] resolved to existing TableGroup [%s]", sqmJoin, existing );
			return visitTableGroup( existing, sqmJoin );
		}

		throw new InterpretationException( null, "SqmFunctionJoin not yet resolved to TableGroup" );
	}

	@Override
	public Object visitQualifiedCteJoin(SqmCteJoin<?> sqmJoin) {
		final var existing = getFromClauseAccess().findTableGroup( sqmJoin.getNavigablePath() );
		if ( existing != null ) {
//			LOG.tracef( "SqmCteJoin [%s] resolved to existing TableGroup [%s]", sqmJoin, existing );
			return visitTableGroup( existing, sqmJoin );
		}

		throw new InterpretationException( null, "SqmCteJoin not yet resolved to TableGroup" );
	}

	@Override
	public Expression visitCrossJoin(SqmCrossJoin<?, ?> sqmJoin) {
		final var existing = getFromClauseAccess().findTableGroup( sqmJoin.getNavigablePath() );
		if ( existing != null ) {
//			LOG.tracef( "SqmCrossJoin [%s] resolved to existing TableGroup [%s]", sqmJoin, existing );
			return visitTableGroup( existing, sqmJoin );
		}

		throw new InterpretationException( null, "SqmCrossJoin not yet resolved to TableGroup" );
	}

	@Override
	public Object visitPluralPartJoin(SqmPluralPartJoin<?, ?> sqmJoin) {
		final var existing = getFromClauseAccess().findTableGroup( sqmJoin.getNavigablePath() );
		if ( existing != null ) {
//			LOG.tracef( "SqmPluralPartJoin [%s] resolved to existing TableGroup [%s]", sqmJoin, existing );
			return visitTableGroup( existing, sqmJoin );
		}

		throw new InterpretationException( null, "SqmPluralPartJoin not yet resolved to TableGroup" );
	}

	@Override
	public Expression visitQualifiedEntityJoin(SqmEntityJoin<?,?> sqmJoin) {
		final var existing = getFromClauseAccess().findTableGroup( sqmJoin.getNavigablePath() );
		if ( existing != null ) {
//			LOG.tracef( "SqmEntityJoin [%s] resolved to existing TableGroup [%s]", sqmJoin, existing );
			return visitTableGroup( existing, sqmJoin );
		}

		throw new InterpretationException( null, "SqmEntityJoin not yet resolved to TableGroup" );
	}

	private Expression visitTableGroup(TableGroup tableGroup, SqmPath<?> path) {
		final var tableGroupModelPart = tableGroup.getModelPart();

		final ModelPart actualModelPart;
		final NavigablePath navigablePath;
		if ( tableGroupModelPart instanceof PluralAttributeMapping pluralAttributeMapping ) {
			actualModelPart = pluralAttributeMapping.getElementDescriptor();
			navigablePath = tableGroup.getNavigablePath().append( actualModelPart.getPartName() );
		}
		else {
			actualModelPart = tableGroupModelPart;
			navigablePath = tableGroup.getNavigablePath();
		}
		return createExpression( tableGroup, navigablePath, actualModelPart, path );
	}

	private Expression createExpression(
			TableGroup tableGroup,
			NavigablePath navigablePath,
			ModelPart actualModelPart,
			SqmPath<?> path) {
		final Expression result;
		if ( actualModelPart instanceof EntityValuedModelPart entityValuedModelPart ) {
			final var inferredEntityMapping = (EntityValuedModelPart) getInferredValueMapping();
			final ModelPart resultModelPart;
			final EntityValuedModelPart interpretationModelPart;
			final TableGroup tableGroupToUse;
			if ( inferredEntityMapping == null ) {
				// When the inferred mapping is null, we try to resolve to the FK by default, which is fine because
				// expansion to all target columns for select and group by clauses is handled in EntityValuedPathInterpretation
				if ( entityValuedModelPart instanceof EntityAssociationMapping associationMapping
						&& isFkOptimizationAllowed( path, associationMapping ) ) {
					// If the table group uses an association mapping that is not a one-to-many,
					// we make use of the FK model part - unless the path is a non-optimizable join,
					// for which we should always use the target's identifier to preserve semantics
					final ModelPart targetPart = associationMapping.getForeignKeyDescriptor().getPart(
							associationMapping.getSideNature()
					);
					if ( entityValuedModelPart.getPartMappingType() == associationMapping.getPartMappingType() ) {
						resultModelPart = targetPart;
					}
					else {
						// If the table group is for a different mapping type i.e. an inheritance subtype,
						// lookup the target part on that mapping type
						resultModelPart = entityValuedModelPart.findSubPart( targetPart.getPartName(), null );
					}
				}
				else if ( entityValuedModelPart instanceof AnonymousTupleEntityValuedModelPart ) {
					// The FK of AnonymousTupleEntityValuedModelParts always refers to the PK, so we can safely use the FK
					resultModelPart = ( (AnonymousTupleEntityValuedModelPart) entityValuedModelPart ).getForeignKeyPart();
				}
				else {
					// Otherwise, we use the identifier mapping of the target entity type
					resultModelPart = entityValuedModelPart.getEntityMappingType().getIdentifierMapping();
				}
				interpretationModelPart = entityValuedModelPart;
				tableGroupToUse = null;
			}
			else if ( inferredEntityMapping instanceof ToOneAttributeMapping toOneAttributeMapping ) {
				// An inverse association is rendered using the associated entity's identifier,
				// so the compared expression must use that identifier as well.
				// For an owning association, we can use the FK target part, which may be a unique key.
				final ModelPart targetPart =
						toOneAttributeMapping.getSideNature() == ForeignKeyDescriptor.Nature.TARGET
								? toOneAttributeMapping.getAssociatedEntityMappingType().getIdentifierMapping()
								: toOneAttributeMapping.getForeignKeyDescriptor().getTargetPart();
				if ( entityValuedModelPart.getPartMappingType() == toOneAttributeMapping.getPartMappingType() ) {
					resultModelPart = targetPart;
				}
				else {
					// If the table group is for a different mapping type i.e. an inheritance subtype,
					// lookup the target part on that mapping type
					resultModelPart = entityValuedModelPart.findSubPart( targetPart.getPartName(), null );
				}
				interpretationModelPart = toOneAttributeMapping;
				tableGroupToUse = null;
			}
			else if ( inferredEntityMapping instanceof EntityCollectionPart collectionPart ) {
				// If the inferred mapping is a collection part, we try to make use of the FK again to avoid joins

				// If the inferred mapping is a collection part, we try to make use of the FK again to avoid joins
				if ( tableGroup.getModelPart() instanceof CollectionPart ) {
					tableGroupToUse = findTableGroup( tableGroup.getNavigablePath().getParent() );
				}
				else {
					tableGroupToUse = tableGroup;
				}

				if ( collectionPart.getCardinality() == EntityCollectionPart.Cardinality.ONE_TO_MANY ) {
					resultModelPart = collectionPart.getAssociatedEntityMappingType().getIdentifierMapping();
				}
				else {
					assert collectionPart.getCardinality() == EntityCollectionPart.Cardinality.MANY_TO_MANY;
					final var manyToManyPart = (ManyToManyCollectionPart) collectionPart;

					if ( entityValuedModelPart == collectionPart ) {
						// When we compare the same collection parts, we can just use the FK part
						resultModelPart = manyToManyPart.getForeignKeyDescriptor().getKeyPart();
					}
					else if ( entityValuedModelPart instanceof EntityAssociationMapping tableGroupAssociation ) {
						// If the table group model part is an association, we check if the FK targets are compatible
						final var pathTargetPart =
								tableGroupAssociation.getForeignKeyDescriptor()
										.getPart( tableGroupAssociation.getSideNature().inverse() );
						final var inferredTargetPart =
								manyToManyPart.getForeignKeyDescriptor()
										.getPart( ForeignKeyDescriptor.Nature.TARGET );

						// If the inferred association and table group association targets are the same,
						// or the table group association refers to the primary key, we can safely use the FK part
						if ( pathTargetPart == inferredTargetPart || tableGroupAssociation.isReferenceToPrimaryKey() ) {
							resultModelPart = tableGroupAssociation.getForeignKeyDescriptor().getKeyPart();
						}
						else {
							// Otherwise, we must force the use of the identifier mapping and possibly create a join,
							// because comparing by primary key is the only sensible thing to do in this case.
							// Note that EntityValuedPathInterpretation does the same
							resultModelPart = collectionPart.getAssociatedEntityMappingType().getIdentifierMapping();
						}
					}
					else if ( entityValuedModelPart instanceof AnonymousTupleEntityValuedModelPart anonymousTupleEntityValuedModelPart ) {
					resultModelPart = anonymousTupleEntityValuedModelPart.getForeignKeyPart();
				}
				else {
						// Since the table group model part is an EntityMappingType,
						// we can render the FK target model part of the inferred collection part,
						// which might be a UK, but usually a PK
						assert entityValuedModelPart instanceof EntityMappingType;
						if ( collectionPart.getCardinality() == EntityCollectionPart.Cardinality.ONE_TO_MANY ) {
							// When the inferred mapping is a one-to-many collection part,
							// we will render the entity identifier mapping for that collection part,
							// so we will have to do the same for the EntityMappingType side
							resultModelPart = collectionPart.getAssociatedEntityMappingType().getIdentifierMapping();
						}
						else {
							resultModelPart =
									manyToManyPart.getForeignKeyDescriptor()
											.getPart( manyToManyPart.getSideNature().inverse() );
						}
					}
				}
				interpretationModelPart = inferredEntityMapping;
			}
			else if ( entityValuedModelPart instanceof AnonymousTupleEntityValuedModelPart ) {
				resultModelPart = ( (AnonymousTupleEntityValuedModelPart) entityValuedModelPart ).getForeignKeyPart();
				interpretationModelPart = inferredEntityMapping;
				tableGroupToUse = null;
			}
			else if ( inferredEntityMapping instanceof EntityMappingType entityMappingType ) {
				if ( entityValuedModelPart instanceof ManyToManyCollectionPart manyToManyPart
						&& manyToManyPart.isReferenceToPrimaryKey()
						&& ( !( path instanceof SqmJoin<?, ?> ) || isFkOptimizationAllowed( path, manyToManyPart ) ) ) {
					// The foreign key in the join table is the identifier of the element
					resultModelPart = manyToManyPart.getForeignKeyDescriptor().getKeyPart();
				}
				else {
					// Render the identifier mapping if the inferred mapping is an EntityMappingType
					resultModelPart = entityMappingType.getIdentifierMapping();
				}
				interpretationModelPart = entityValuedModelPart;
				tableGroupToUse = null;
			}
			else {
				throw new AssertionFailure( "Unexpected inferred entity mapping type" );
			}

			final EntityMappingType treatedMapping;
			if ( path instanceof SqmTreatedPath<?, ?> treatedPath
					&& treatedPath.getTreatTarget().getPersistenceType() == ENTITY ) {
				final var treatTarget = treatedPath.getTreatTarget();
				treatedMapping =
						getMappingMetamodel()
								.findEntityDescriptor( treatTarget.getTypeName() );
			}
			else {
				treatedMapping = interpretationModelPart.getEntityMappingType();
			}

			result = EntityValuedPathInterpretation.from(
					navigablePath,
					tableGroupToUse == null ? tableGroup : tableGroupToUse,
					resultModelPart,
					interpretationModelPart,
					treatedMapping,
					this
			);
		}
		else if ( actualModelPart instanceof EmbeddableValuedModelPart mapping ) {
			result = new EmbeddableValuedPathInterpretation<>(
					mapping.toSqlExpression(
							findTableGroup( navigablePath.getParent() ),
							currentClauseStack.getCurrent(),
							this,
							getSqlAstCreationState()
					),
					navigablePath,
					mapping,
					tableGroup
			);
		}
		else {
			final var mapping = actualModelPart.asBasicValuedModelPart();
			if ( mapping != null ) {
				final var tableReference = tableGroup.resolveTableReference(
						navigablePath.append( actualModelPart.getPartName() ),
						mapping,
						mapping.getContainingTableExpression()
				);

				final var expression =
						getSqlExpressionResolver()
								.resolveSqlExpression( tableReference, mapping );
				final ColumnReference columnReference;
				if ( expression instanceof ColumnReference columnRef ) {
					columnReference = columnRef;
				}
				else if ( expression instanceof SqlSelectionExpression sqlSelectionExpression ) {
					columnReference = (ColumnReference) sqlSelectionExpression.getSelection().getExpression();
				}
				else {
					throw new UnsupportedOperationException( "Unsupported basic-valued path expression : " + expression );
				}
				result = new BasicValuedPathInterpretation<>(
						columnReference,
						navigablePath,
						mapping,
						tableGroup
				);
			}
			else if ( actualModelPart instanceof AnonymousTupleTableGroupProducer tableGroupProducer ) {
				final var subPart = tableGroupProducer.findSubPart(
						CollectionPart.Nature.ELEMENT.getName(),
						null
				);
				if ( subPart != null ) {
					return createExpression( tableGroup, navigablePath, subPart, path );
				}
				else {
					throw new SemanticException(
							"The derived SqmFrom" + ( (AnonymousTupleType<?>) path.getReferencedPathSource() ).getComponentNames() + " can not be used in a context where the expression needs to " +
									"be expanded to identifying parts, because a derived model part does not have identifying parts. " +
									"Replace uses of the root with paths instead e.g. `derivedRoot.get(\"alias1\")` or `derivedRoot.alias1`", (String) null
					);
				}
			}
			else if ( actualModelPart instanceof DiscriminatedAssociationModelPart discriminatedAssociationModelPart ) {
				result = DiscriminatedAssociationPathInterpretation.from(
						navigablePath,
						discriminatedAssociationModelPart,
						tableGroup,
						this
				);
			}
			else {
				throw new SemanticException(
						"The SqmFrom node [" + path + "] can not be used in a context where the expression needs to " +
								"be expanded to identifying parts, because the model part [" + actualModelPart +
								"] does not have identifying parts.", (String) null
				);
			}
		}

		return withTreatRestriction( result, path );
	}

	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// SqmPath

	@Override
	public Expression visitBasicValuedPath(SqmBasicValuedSimplePath<?> sqmPath) {
		final var foreignKey = ForeignKeyAssignment.resolve( sqmPath, this );
		final BasicValuedPathInterpretation<?> path = foreignKey != null
				? BasicValuedPathInterpretation.from( sqmPath, foreignKey, this )
				: prepareReusablePath(
						sqmPath,
						() -> BasicValuedPathInterpretation.from(
								sqmPath,
								this,
								jpaQueryComplianceEnabled
						)
				);
		Expression result = path;
		if ( isDuration( sqmPath.getNodeType() ) ) {

			// Durations are stored (at least by default)
			// in a NUMERIC column in seconds with fractional
			// seconds in the decimal places
			// which we need to convert to the given unit
			//
			// This does not work at all for a Duration
			// mapped to a VARCHAR column, in which case
			// we would need to parse the weird format
			// defined by java.time.Duration (a bit hard
			// to do without some custom function).
			// Nor does it work for databases which have
			// a well-defined INTERVAL type, but that is
			// something we could implement.

			//first let's apply the propagated scale
			Expression scaledExpression = applyScale( toSqlExpression( path ) );

			// we use SECOND, not NATIVE, as the unit
			// because that's how a Duration is persisted
			// in a database table column, and how it's
			// returned to a Java client

			if ( adjustedTimestamp != null ) {
				if ( appliedByUnit != null ) {
					throw new IllegalStateException();
				}
				// we're adding this variable duration to the
				// given date or timestamp, producing an
				// adjusted date or timestamp
				result = timestampadd().expression(
						(ReturnableType<?>) adjustedTimestampType,
						new DurationUnit( SECOND, basicType( Long.class ) ),
						scaledExpression,
						adjustedTimestamp
				);
			}
			else if ( appliedByUnit != null ) {
				// we're applying the 'by unit' operator,
				// producing a literal scalar value, so
				// we must convert this duration from
				// nanoseconds to the given unit
				result = unitConversion( scaledExpression );
			}
			else {
				// a "bare" Duration value in nanoseconds
				result = scaledExpression;
			}
		}

		return withTreatRestriction( result, sqmPath );
	}

	private Expression unitConversion(Expression scaledExpression) {
		final var durationType = (BasicValuedMapping) scaledExpression.getExpressionType();
		final var scalarType = (BasicValuedMapping) appliedByUnit.getNodeType();
		final var duration =
				durationType.getSingleJdbcMapping().getJdbcType().isInterval()
						// For interval types, we need to extract the epoch for integer arithmetic for the 'by unit' operator
						? new Duration( extractEpoch( scaledExpression ), SECOND, durationType )
						// Durations are stored as nanoseconds (see DurationJavaType)
						: new Duration( scaledExpression, NANOSECOND, durationType );
		return new Conversion( duration, appliedByUnit.getUnit().getUnit(), scalarType );
	}

	private Expression extractEpoch(Expression intervalExpression) {
		final var intType = getTypeConfiguration().getBasicTypeForJavaType( Integer.class );
		final var patternRenderer = new PatternRenderer(
				getDialect().getTemporalOperationSupport().extractPattern( EPOCH )
		);
		return new SelfRenderingFunctionSqlAstExpression<>(
				"extract",
				(sqlAppender, sqlAstArguments, returnType, walker) ->
						patternRenderer.render( sqlAppender, sqlAstArguments, walker ),
				Arrays.asList( new ExtractUnit( EPOCH, intType ), intervalExpression ),
				intType,
				intType
		);
	}

	@Override
	public Expression visitEmbeddableValuedPath(SqmEmbeddedValuedSimplePath<?> sqmPath) {
		final var foreignKey = ForeignKeyAssignment.resolve( sqmPath, this );
		if ( foreignKey != null ) {
			return EmbeddableValuedPathInterpretation.from( sqmPath, foreignKey, this );
		}
		return withTreatRestriction(
				prepareReusablePath(
						sqmPath,
						() -> EmbeddableValuedPathInterpretation.from(
								sqmPath,
								this,
								jpaQueryComplianceEnabled
						)
				),
				sqmPath
		);
	}

	@Override
	public Expression visitAnyValuedValuedPath(SqmAnyValuedSimplePath<?> sqmPath) {
		final var currentClause = getCurrentClauseStack().getCurrent();
		return withTreatRestriction(
				currentClause == Clause.INSERT || currentClause == Clause.SET
						? DiscriminatedAssociationPathInterpretation.from( sqmPath, this )
						: prepareReusablePath( sqmPath, () -> DiscriminatedAssociationPathInterpretation.from( sqmPath, this ) ),
				sqmPath
		);
	}

	@Override
	public Expression visitNonAggregatedCompositeValuedPath(NonAggregatedCompositeSimplePath<?> sqmPath) {
		return withTreatRestriction(
				prepareReusablePath(
						sqmPath,
						() -> NonAggregatedCompositeValuedPathInterpretation.from( sqmPath, this, this )
				),
				sqmPath
		);
	}

	@Override
	public Expression visitEntityValuedPath(SqmEntityValuedSimplePath<?> sqmPath) {
		final var inferredMapping = getInferredValueMapping();
		final var foreignKey = inferredMapping == null ? ForeignKeyAssignment.resolve( sqmPath, this ) : null;
		if ( foreignKey != null ) {
			return EntityValuedPathInterpretation.from( sqmPath, foreignKey, this );
		}
		final var fromClauseIndex = getFromClauseIndex();
		if ( inferredMapping instanceof EntityMappingType
				&& resolveMappingModelExpressible( sqmPath, getMappingMetamodel(), fromClauseIndex::findTableGroup )
						instanceof ToOneAttributeMapping toOne
				&& toOne.getSideNature() == ForeignKeyDescriptor.Nature.KEY
				&& !toOne.isReferenceToPrimaryKey() ) {
			final var owner = prepareReusablePath( fromClauseIndex, sqmPath, group -> {} );
			return withTreatRestriction( associationIdentifier( sqmPath.getNavigablePath(), owner, toOne ), sqmPath );
		}
		return withTreatRestriction(
				prepareReusablePath(
						sqmPath,
						fromClauseIndexStack.getCurrent(),
						() -> EntityValuedPathInterpretation.from( sqmPath, inferredMapping, this ),
						isGroupedOrSortedToOne( sqmPath, fromClauseIndex )
				),
				sqmPath
		);
	}

	/// Grouping or sorting by a to-one must not lose rows, so the target of the
	/// association may only be left joined, or not joined at all.
	private boolean isGroupedOrSortedToOne(SqmEntityValuedSimplePath<?> sqmPath, FromClauseIndex fromClauseIndex) {
		final var currentClause = getCurrentClauseStack().getCurrent();
		return ( currentClause == Clause.GROUP || currentClause == Clause.ORDER )
			&& resolveMappingModelExpressible( sqmPath, getMappingMetamodel(), fromClauseIndex::findTableGroup )
					instanceof ToOneAttributeMapping toOne
			&& toOne.getSideNature() == ForeignKeyDescriptor.Nature.KEY;
	}

	/// Resolve the identifier using the unique key stored on the owner. Keep the lookup in the
	/// expression so it can also be used in an ON clause or copied into a collection-table delete.
	private Expression associationIdentifier(NavigablePath path, TableGroup owner, ToOneAttributeMapping toOne) {
		final var join = toOne.createTableGroupJoin( path, owner, null, null, SqlAstJoinType.INNER, false, true, this );
		final var target = join.getJoinedGroup();
		target.getPrimaryTableReference(); // initialize the join predicate and association restrictions
		final var entity = toOne.getAssociatedEntityMappingType();
		final var identifier = selectKey( entity.getIdentifierMapping(), target, join.getPredicate() );
		return new EntityValuedPathInterpretation<>( identifier, path, target, entity );
	}

	private Expression selectKey(ValuedModelPart key, TableGroup target, Predicate predicate) {
		final List<Expression> scalars = new ArrayList<>( key.getJdbcTypeCount() );
		key.forEachSelectable( (index, column) -> {
			final var query = new QuerySpec( false );
			query.getFromClause().addRoot( target );
			query.applyPredicate( predicate );
			final var table = target.resolveTableReference( column.getContainingTableExpression() );
			query.getSelectClause().addSqlSelection( new SqlSelectionImpl(
					getSqlExpressionResolver().resolveSqlExpression( table, column ) ) );
			scalars.add( new SelectStatement( query ) );
		} );
		return key.asBasicValuedModelPart() == null ? new SqlTuple( scalars, key ) : scalars.get( 0 );
	}

	@Override
	@Internal
	public Expression visitAnyDiscriminatorTypeExpression(AnyDiscriminatorSqmPath<?> sqmPath) {
		return withTreatRestriction(
				prepareReusablePath(
						sqmPath,
						() -> AnyDiscriminatorPathInterpretation.from( sqmPath, this )
				),
				sqmPath
		);
	}

	@Override
	public Expression visitPluralValuedPath(SqmPluralValuedSimplePath<?> sqmPath) {
		return withTreatRestriction(
				prepareReusablePath( sqmPath, () -> PluralValuedSimplePathInterpretation.from( sqmPath, this ) ),
				sqmPath
		);
	}

	@Override
	public Object visitFkExpression(SqmFkExpression<?> fkExpression) {
		final var toOnePath = fkExpression.getLhs();
		final var lhs = toOnePath.getLhs();
		prepareReusablePath( lhs, () -> null );
		final var tableGroup = getFromClauseIndex().findTableGroup( lhs.getNavigablePath() );
		final var subPart =
				tableGroup.getModelPart()
						.findSubPart( toOnePath.getReferencedPathSource().getPathName(), null );
		assert subPart instanceof ToOneAttributeMapping;

		final var toOneMapping = (ToOneAttributeMapping) subPart;
		final var fkDescriptor = toOneMapping.getForeignKeyDescriptor();
		final var keyPath = fkExpression.getNavigablePath();
		var target = findTableGroupOnCurrentFromClause( keyPath );
		if ( target == null ) {
			final var owner = getActualTableGroup( tableGroup, toOnePath );
			final var join = toOneMapping.createInverseKeyLookup( toOnePath.getNavigablePath(), owner, this );
			if ( join != null ) {
				target = join.getJoinedGroup();
				// A join added here would be out of scope in ON. A correlated owner
				// cannot introduce a left join into the current query either.
				if ( currentlyProcessingJoin != null || !owner.canUseLeftJoins()
						|| findTableGroupOnCurrentFromClause( lhs.getNavigablePath() ) == null ) {
					return selectKey( fkDescriptor.getTargetPart(), target, join.getPredicate() );
				}
				owner.addTableGroupJoin( join );
				// Reuse the lookup for fk() only, independently of any association join.
				getFromClauseIndex().registerTableGroup( keyPath, target );
			}
		}
		if ( target != null ) {
			final var key = fkDescriptor.getTargetPart();
			return createExpression( target, keyPath.append( key.getPartName() ), key, fkExpression );
		}
		final var tableReference = tableGroup.resolveTableReference( toOneMapping.getContainingTableExpression() );

		final var fkKeyPart = fkDescriptor.getPart( toOneMapping.getSideNature() );
		final var basicFkPart = fkKeyPart.asBasicValuedModelPart();
		if ( basicFkPart != null ) {
			return getSqlExpressionResolver().resolveSqlExpression(
					tableReference,
					basicFkPart
			);
		}
		else {
			assert fkKeyPart instanceof EmbeddableValuedModelPart;
			final var compositeFkPart = (EmbeddableValuedModelPart) fkKeyPart;
			final int count = compositeFkPart.getJdbcTypeCount();
			final ArrayList<Expression> tupleElements = new ArrayList<>( count );
			for ( int i = 0; i < count; i++ ) {
				tupleElements.add(
						getSqlExpressionResolver().resolveSqlExpression(
								tableReference,
								compositeFkPart.getSelectable( i )
						)
				);
			}
			return new SqlTuple( tupleElements, compositeFkPart );
		}
	}

	@Override
	public Object visitDiscriminatorPath(DiscriminatorSqmPath<?> sqmPath) {
		return prepareReusablePath(
				sqmPath,
				() -> {
					registerTypeUsage( sqmPath );
					return DiscriminatorPathInterpretation.from( sqmPath, this );
				}
		);
	}

	protected Expression createMinOrMaxIndexOrElement(
			AbstractSqmSpecificPluralPartPath<?> pluralPartPath,
			boolean index,
			String functionName) {
		// Try to create a lateral sub-query join if possible which allows the re-use of the expression
		return getDialect().getSubquerySupport().supports( LATERAL )
				? createLateralJoinExpression( pluralPartPath, index, functionName )
				: createCorrelatedAggregateSubQuery( pluralPartPath, index, functionName );
	}

	@Override
	public Expression visitElementAggregateFunction(SqmElementAggregateFunction<?> path) {
		return createMinOrMaxIndexOrElement( path, false, path.getFunctionName() );
	}

	@Override
	public Expression visitIndexAggregateFunction(SqmIndexAggregateFunction<?> path) {
		return createMinOrMaxIndexOrElement( path, true, path.getFunctionName() );
	}

	@Override
	public Expression visitFunctionPath(SqmFunctionPath<?> functionPath) {
		final var navigablePath = functionPath.getNavigablePath();
		final var tableGroup = getFromClauseAccess().findTableGroup( navigablePath );
		if ( tableGroup == null ) {
			final var functionExpression =
					(Expression) visitWithRequiredResult( functionPath.getFunction() );
			if ( functionExpression.getExpressionType().getSingleJdbcMapping().getJdbcType()
					instanceof AggregateJdbcType aggregateJdbcType ) {
				final var embeddableFunctionTableGroup =
						new EmbeddableFunctionTableGroup(
								navigablePath,
								aggregateJdbcType.getEmbeddableMappingType(),
								functionExpression
						);
				getFromClauseAccess()
						.registerTableGroup( navigablePath, embeddableFunctionTableGroup );
				return embeddableFunctionTableGroup;
			}
			else {
				return functionExpression;
			}
		}
		else {
			return tableGroup;
		}
	}

	@Override
	public Expression visitCorrelation(SqmCorrelation<?, ?> correlation) {
		final var resolved = getFromClauseAccess().findTableGroup( correlation.getNavigablePath() );
		if ( resolved != null ) {
//			LOG.tracef( "SqmCorrelation [%s] resolved to existing TableGroup [%s]", correlation, resolved );
			return visitTableGroup( resolved, correlation );
		}
		throw new InterpretationException( null, "SqmCorrelation not yet resolved to TableGroup" );
	}

	@Override
	public Expression visitTreatedPath(SqmTreatedPath<?, ?> sqmTreatedPath) {
		prepareReusablePath( sqmTreatedPath, () -> null );
		final var resolved = getFromClauseAccess().findTableGroup( sqmTreatedPath.getNavigablePath() );
		if ( resolved != null ) {
//			LOG.tracef( "SqmTreatedPath [%s] resolved to existing TableGroup [%s]", sqmTreatedPath, resolved );
			return visitTableGroup( resolved, sqmTreatedPath );
		}
		throw new InterpretationException( null, "SqmTreatedPath not yet resolved to TableGroup" );
	}


	@Override
	public Expression visitPluralAttributeSizeFunction(SqmCollectionSize function) {
		final var pluralPath = function.getPluralPath();

		prepareReusablePath( pluralPath, () -> null );
		final var navigablePath = pluralPath.getNavigablePath();
		final var parentTableGroup =
				getFromClauseAccess()
						.getTableGroup( navigablePath.getParent() );
		assert parentTableGroup != null;

		final var pluralAttributeMapping =
				(PluralAttributeMapping)
						parentTableGroup.getModelPart()
								.findSubPart( navigablePath.getLocalName(), null );
		assert pluralAttributeMapping != null;

		final var subQuerySpec = new QuerySpec( false );
		pushProcessingState(
				new SqlAstQueryPartProcessingStateImpl(
						subQuerySpec,
						getCurrentProcessingState(),
						this,
						currentClauseStack::getCurrent,
						false
				)
		);
		try {
			createCollectionSubQueryRoot( pluralAttributeMapping, parentTableGroup,
					navigablePath, subQuerySpec );

			final var functionDescriptor = resolveFunction( "count" );
			final var integerType =
					getMappingMetamodel().getTypeConfiguration()
							.getBasicTypeForJavaType( Integer.class );
			final var expression = new SelfRenderingAggregateFunctionSqlAstExpression<>(
					functionDescriptor.getName(),
					functionDescriptor,
					singletonList( Star.INSTANCE ),
					null,
					integerType,
					integerType
			);
			subQuerySpec.getSelectClause()
					.addSqlSelection( new SqlSelectionImpl( expression ) );
		}
		finally {
			popProcessingStateStack();
		}
		return new SelectStatement( subQuerySpec );
	}

	/// Build the correlated collection root with the same restrictions as an association join.
	private TableGroup createCollectionSubQueryRoot(
			PluralAttributeMapping collection,
			TableGroup ownerTableGroup,
			NavigablePath path,
			QuerySpec subQuery) {
		final var tableGroup = collection.createSubqueryRootTableGroup( path, subQuery::applyPredicate, this );
		getFromClauseAccess().registerTableGroup( path, tableGroup );
		registerPluralTableGroupParts( tableGroup );
		subQuery.getFromClause().addRoot( tableGroup );
		subQuery.applyPredicate( collection.getKeyDescriptor().generateJoinPredicate( ownerTableGroup, tableGroup, this ) );
		return tableGroup;
	}

	@Override
	public Object visitIndexedPluralAccessPath(SqmIndexedCollectionAccessPath<?> path) {
		// SemanticQueryBuilder applies the index expression to the generated join
		return visitWithRequiredResult( path.getLhs() );
	}

	@Override
	public Object visitMapEntryFunction(SqmMapEntryReference<?, ?> entryRef) {
		final var mapPath = entryRef.getMapPath();
		prepareReusablePath( mapPath, () -> null );

		final var mapNavigablePath = mapPath.getNavigablePath();
		final var tableGroup = getFromClauseAccess().resolveTableGroup(
				mapNavigablePath,
				(navigablePath) -> {
					final var parentTableGroup =
							getFromClauseAccess()
									.getTableGroup( mapNavigablePath.getParent() );
					final var mapAttribute =
							(PluralAttributeMapping)
									parentTableGroup.getModelPart()
											.findSubPart( mapNavigablePath.getLocalName(), null );
					final var tableGroupJoin = mapAttribute.createTableGroupJoin(
							mapNavigablePath,
							parentTableGroup,
							null,
							null,
							SqlAstJoinType.INNER,
							false,
							false,
							this
					);
					parentTableGroup.addTableGroupJoin( tableGroupJoin );
					return tableGroupJoin.getJoinedGroup();
				}
		);

		final var mapDescriptor = (PluralAttributeMapping) tableGroup.getModelPart();

		final var indexDescriptor = mapDescriptor.getIndexDescriptor();
		final var indexNavigablePath = mapNavigablePath.append( indexDescriptor.getPartName() );
		final DomainResult<?> indexResult = indexDescriptor.createDomainResult(
				indexNavigablePath,
				tableGroup,
				null,
				this
		);
		registerProjectionUsageFromDescriptor( tableGroup, indexDescriptor );

		final var valueDescriptor = mapDescriptor.getElementDescriptor();
		final var valueNavigablePath = mapNavigablePath.append( valueDescriptor.getPartName() );
		final DomainResult<?> valueResult =
				valueDescriptor.createDomainResult( valueNavigablePath, tableGroup,
						null, this );
		registerProjectionUsageFromDescriptor( tableGroup, valueDescriptor );

		//noinspection rawtypes
		return new DomainResultProducer<Map.Entry>() {
			@Override
			public DomainResult<Map.Entry> createDomainResult(
					String resultVariable,
					DomainResultCreationState creationState) {
				return new SqmMapEntryResult<>( indexResult, valueResult, resultVariable,
						getTypeConfiguration().getJavaTypeRegistry()
								.resolveDescriptor( Map.Entry.class ) );
			}
			@Override
			public void applySqlSelections(DomainResultCreationState creationState) {
				throw new UnsupportedOperationException();
			}
		};
	}

	private void registerProjectionUsageFromDescriptor(TableGroup tableGroup, CollectionPart descriptor) {
		if ( descriptor instanceof EntityCollectionPart entityCollectionPart ) {
			final var entityMappingType = entityCollectionPart.getEntityMappingType();
			final var partTableGroup = ( (PluralTableGroup) tableGroup ).getTableGroup( descriptor.getNature() );
			registerEntityNameUsage( partTableGroup, EntityNameUse.PROJECTION, entityMappingType.getEntityName(), true );
		}
	}

	protected Expression createCorrelatedAggregateSubQuery(
			AbstractSqmSpecificPluralPartPath<?> pluralPartPath,
			boolean index,
			String function) {
		prepareReusablePath( pluralPartPath.getLhs(), () -> null );

		final var parentFromClauseAccess = getFromClauseAccess();
		final var ownerTableGroup = parentFromClauseAccess.getTableGroup(
				pluralPartPath.getPluralDomainPath().getNavigablePath().getParent() );
		final var pluralAttributeMapping =
				(PluralAttributeMapping)
						determineValueMapping( pluralPartPath.getPluralDomainPath() );

		final var subQuerySpec = new QuerySpec( false );

		pushProcessingState(
				new SqlAstQueryPartProcessingStateImpl(
						subQuerySpec,
						getCurrentProcessingState(),
						this,
						currentClauseStack::getCurrent,
						false
				)
		);
		try {
			final var tableGroup = createCollectionSubQueryRoot( pluralAttributeMapping, ownerTableGroup,
					pluralPartPath.getNavigablePath(), subQuerySpec );

			final var functionDescriptor = resolveFunction( function );
			final var collectionPart = index
					? pluralAttributeMapping.getIndexDescriptor()
					: pluralAttributeMapping.getElementDescriptor();
			final ModelPart modelPart;
			if ( collectionPart instanceof OneToManyCollectionPart toManyPart ) {
				modelPart = toManyPart.getAssociatedEntityMappingType().getIdentifierMapping();
//				modelPart = pluralAttributeMapping.getKeyDescriptor().getTargetPart();
			}
			else if ( collectionPart instanceof ManyToManyCollectionPart manyToManyCollectionPart ) {
				modelPart = manyToManyCollectionPart.getKeyTargetMatchPart();
			}
			else {
				modelPart = collectionPart;
			}
			final List<Expression> arguments = new ArrayList<>( 1 );
			final var navigablePath = pluralPartPath.getNavigablePath();
			final int jdbcTypeCount = modelPart.getJdbcTypeCount();
			final List<Expression> tupleElements =
					jdbcTypeCount == 1
							? arguments
							: new ArrayList<>( jdbcTypeCount );
			modelPart.forEachSelectable(
					(selectionIndex, selectionMapping) -> tupleElements.add(
							new ColumnReference(
									tableGroup.resolveTableReference(
											navigablePath,
											(ValuedModelPart) modelPart,
											selectionMapping.getContainingTableExpression()
									),
									selectionMapping
							)
					)
			);
			if ( jdbcTypeCount != 1 ) {
				arguments.add( new SqlTuple( tupleElements, modelPart ) );
			}
			final var expression = new SelfRenderingAggregateFunctionSqlAstExpression<>(
					functionDescriptor.getName(),
					functionDescriptor,
					arguments,
					null,
					(ReturnableType<?>)
							castNonNull( functionDescriptor.getReturnTypeResolver()
									.resolveFunctionReturnType( () -> null, arguments ) )
									.getJdbcMapping(),
					modelPart
			);
			subQuerySpec.getSelectClause()
					.addSqlSelection( new SqlSelectionImpl( expression ) );
		}
		finally {
			popProcessingStateStack();
		}
		return new SelectStatement( subQuerySpec );
	}

	private AbstractSqmSelfRenderingFunctionDescriptor resolveFunction(String function) {
		return (AbstractSqmSelfRenderingFunctionDescriptor)
				getSqmFunctionRegistry()
						.findFunctionDescriptor( function );
	}

	protected Expression createLateralJoinExpression(
			AbstractSqmSpecificPluralPartPath<?> pluralPartPath,
			boolean index,
			String functionName) {
		prepareReusablePath( pluralPartPath.getLhs(), () -> null );

		final var pluralAttributeMapping =
				(PluralAttributeMapping)
						determineValueMapping( pluralPartPath.getPluralDomainPath() );
		final var parentFromClauseAccess = getFromClauseAccess();
		final var ownerTableGroup = parentFromClauseAccess.getTableGroup(
				pluralPartPath.getPluralDomainPath().getNavigablePath().getParent() );
		final var parentTableGroup = parentFromClauseAccess.findTableGroup(
				pluralPartPath.getNavigablePath().getParent()
		);
		final var collectionPart = index
				? pluralAttributeMapping.getIndexDescriptor()
				: pluralAttributeMapping.getElementDescriptor();
		final ModelPart modelPart;
		if ( collectionPart instanceof OneToManyCollectionPart toManyPart ) {
			modelPart = toManyPart.getAssociatedEntityMappingType().getIdentifierMapping();
//				modelPart = pluralAttributeMapping.getKeyDescriptor().getTargetPart();
		}
		else if ( collectionPart instanceof ManyToManyCollectionPart manyToManyCollectionPart ) {
			modelPart = manyToManyCollectionPart.getKeyTargetMatchPart();
		}
		else {
			modelPart = collectionPart;
		}
		final int jdbcTypeCount = modelPart.getJdbcTypeCount();
		final String pathName = functionName + ( index ? "_index" : "_element" );
		// The path of the plural part is specific to the collection and to the function,
		// so each collection of the parent gets a lateral join of its own
		final var queryPath = pluralPartPath.getNavigablePath().append( pathName );
		TableGroup lateralTableGroup = parentFromClauseAccess.findTableGroup( queryPath );
		if ( lateralTableGroup == null ) {
			final String identifierVariable =
					getSqlAliasBaseGenerator()
							.createSqlAliasBase( pluralAttributeMapping.getSqlAliasStem() )
							.generateNewAlias()
							+ "_" + pathName;
			final var subQuerySpec = new QuerySpec( false );
			pushProcessingState(
					new SqlAstQueryPartProcessingStateImpl(
							subQuerySpec,
							getCurrentProcessingState(),
							this,
							currentClauseStack::getCurrent,
							false
					)
			);
			try {
				final var tableGroup = createCollectionSubQueryRoot( pluralAttributeMapping, ownerTableGroup,
						pluralPartPath.getNavigablePath(), subQuerySpec );

				final List<String> columnNames = new ArrayList<>( jdbcTypeCount );
				final List<ColumnReference> resultColumnReferences = new ArrayList<>( jdbcTypeCount );
				final var navigablePath = pluralPartPath.getNavigablePath();
				final var max = switch ( functionName.toLowerCase( Locale.ROOT ) ) {
					case "max" -> true;
					case "min" -> false;
					default -> null;
				};
				final var functionDescriptor = resolveFunction( functionName );
				final List<ColumnReference> subQueryColumns = new ArrayList<>( jdbcTypeCount );
				modelPart.forEachSelectable(
						(selectionIndex, selectionMapping) -> {
							final var columnReference = new ColumnReference(
									tableGroup.resolveTableReference(
											navigablePath,
											(ValuedModelPart) modelPart,
											selectionMapping.getContainingTableExpression()
									),
									selectionMapping
							);
							final String columnName =
									selectionMapping.isFormula()
											? "col" + columnNames.size()
											: selectionMapping.getSelectionExpression();
							columnNames.add( columnName );
							subQueryColumns.add( columnReference );
							if ( max != null ) {
								subQuerySpec.addSortSpecification(
										new SortSpecification(
												columnReference,
												max ? SortDirection.DESCENDING : SortDirection.ASCENDING
										)
								);
							}
						}
				);

				if ( max != null ) {
					for ( int i = 0; i < subQueryColumns.size(); i++ ) {
						subQuerySpec.getSelectClause().addSqlSelection(
								new SqlSelectionImpl( i, subQueryColumns.get( i ) )
						);
						resultColumnReferences.add(
								new ColumnReference(
										identifierVariable,
										columnNames.get( i ),
										false,
										null,
										subQueryColumns.get( i ).getJdbcMapping()
								)
						);
					}
					subQuerySpec.setFetchClauseExpression(
							new QueryLiteral<>( 1, basicType( Integer.class ) ),
							FetchClauseType.ROWS_ONLY
					);
				}
				else {
					final var arguments =
							jdbcTypeCount == 1
									? subQueryColumns
									: singletonList( new SqlTuple( subQueryColumns, modelPart ) );
					final var expression = new SelfRenderingAggregateFunctionSqlAstExpression<>(
							functionDescriptor.getName(),
							functionDescriptor,
							arguments,
							null,
							(ReturnableType<?>)
									castNonNull( functionDescriptor.getReturnTypeResolver()
											.resolveFunctionReturnType( () -> null, arguments ) )
											.getJdbcMapping(),
							modelPart
					);

					subQuerySpec.getSelectClause().addSqlSelection( new SqlSelectionImpl( expression ) );
					resultColumnReferences.add(
							new ColumnReference(
									identifierVariable,
									columnNames.get( 0 ),
									false,
									null,
									expression.getExpressionType().getSingleJdbcMapping()
							)
					);
				}
				lateralTableGroup = new QueryPartTableGroup(
						queryPath,
						null,
						new SelectStatement( subQuerySpec ),
						identifierVariable,
						columnNames,
						getCompatibleTableExpressions( modelPart ),
						true,
						false,
						getSessionFactory()
				);
				if ( currentlyProcessingJoin == null ) {
					parentTableGroup.addTableGroupJoin(
							new TableGroupJoin(
									lateralTableGroup.getNavigablePath(),
									SqlAstJoinType.LEFT,
									lateralTableGroup
							)
					);
				}
				else {
					// In case this is used in the ON condition, we must prepend this lateral join
					final TableGroup targetTableGroup;
					if ( currentlyProcessingJoin.getLhs() == null ) {
						targetTableGroup = parentFromClauseAccess.getTableGroup(
								currentlyProcessingJoin.findRoot().getNavigablePath()
						);
					}
					else {
						targetTableGroup = parentFromClauseAccess.getTableGroup(
								currentlyProcessingJoin.getLhs().getNavigablePath()
						);
					}
					// Many databases would support modelling this as nested table group join,
					// but at least SQL Server doesn't like that, saying that the correlated columns can't be "bound"
					// Since there is no dependency on the currentlyProcessingJoin, we can safely prepend this join
					targetTableGroup.prependTableGroupJoin(
							currentlyProcessingJoin.getNavigablePath(),
							new TableGroupJoin(
									lateralTableGroup.getNavigablePath(),
									SqlAstJoinType.LEFT,
									lateralTableGroup
							)
					);
				}
				parentFromClauseAccess.registerTableGroup( lateralTableGroup.getNavigablePath(), lateralTableGroup );
				if ( jdbcTypeCount == 1 ) {
					final var resulltColumnReference = resultColumnReferences.get( 0 );
					return new SelfRenderingFunctionSqlAstExpression<>(
							pathName,
							(sqlAppender, sqlAstArguments, returnType, walker)
									-> sqlAstArguments.get( 0 ).accept( walker ),
							resultColumnReferences,
							(ReturnableType<?>) resulltColumnReference.getJdbcMapping(),
							resulltColumnReference.getJdbcMapping()
					);
				}
				else {
					return new SqlTuple( resultColumnReferences, modelPart );
				}
			}
			finally {
				popProcessingStateStack();
			}
		}
		final var tableReference =
				(QueryPartTableReference)
						lateralTableGroup.getPrimaryTableReference();
		final String identifierVariable = tableReference.getIdentificationVariable();
		if ( jdbcTypeCount == 1 ) {
			final var sqlSelections =
					tableReference.getQueryPart().getFirstQuerySpec()
							.getSelectClause().getSqlSelections();
			final var selectionJdbcMapping =
					sqlSelections.get( 0 ).getExpressionType()
							.getSingleJdbcMapping();
			return new SelfRenderingFunctionSqlAstExpression<>(
					pathName,
					(sqlAppender, sqlAstArguments, returnType, walker)
							-> sqlAstArguments.get( 0 ).accept( walker ),
					singletonList(
							new ColumnReference(
									identifierVariable,
									tableReference.getColumnNames().get( 0 ),
									false,
									null,
									selectionJdbcMapping
							)
					),
					(ReturnableType<?>) selectionJdbcMapping,
					sqlSelections.get( 0 ).getExpressionType()
			);
		}
		else {
			final List<ColumnReference> resultColumnReferences = new ArrayList<>( jdbcTypeCount );
			modelPart.forEachSelectable(
					(selectionIndex, selectionMapping) -> resultColumnReferences.add(
							new ColumnReference(
									identifierVariable,
									tableReference.getColumnNames().get( selectionIndex ),
									false,
									null,
									selectionMapping.getJdbcMapping()
							)
					)
			);
			return new SqlTuple( resultColumnReferences, modelPart );
		}
	}

	private static Set<String> getCompatibleTableExpressions(ModelPart modelPart) {
		final var basicPart = modelPart.asBasicValuedModelPart();
		if ( basicPart != null ) {
			return singleton( basicPart.getContainingTableExpression() );
		}
		else if ( modelPart instanceof EmbeddableValuedModelPart embeddableValuedModelPart ) {
			return singleton( embeddableValuedModelPart.getContainingTableExpression() );
		}
		else {
			return emptySet();
		}
	}

	private Expression withTreatRestriction(Expression expression, SqmPath<?> path) {
		final var lhs = path instanceof SqmTreatedPath<?, ?> ? path : path.getLhs();
		if ( lhs instanceof SqmTreatedPath<?, ?> treatedPath ) {
			final var treatTarget = treatedPath.getTreatTarget();
			final var treatTargetJavaType = treatTarget.getJavaType();
			final var wrappedPath = treatedPath.getWrappedPath();
			final var originalJavaType = wrappedPath.getJavaType();
			if ( treatTargetJavaType.isAssignableFrom( originalJavaType ) ) {
				// Treating a node to a super type can be ignored
				return expression;
			}
			if ( treatTarget instanceof EmbeddableDomainType<?> ) {
				// For embedded treats we simply register a TREAT use
				final var tableGroup = getFromClauseIndex().findTableGroup( wrappedPath.getNavigablePath() );
				registerEntityNameUsage( tableGroup, EntityNameUse.TREAT, treatTarget.getTypeName(), false );
				return expression;
			}
			if ( !( expression.getExpressionType() instanceof BasicValuedMapping ) ) {
				// A case wrapper for non-basic paths is not possible,
				// because a case expression must return a scalar value.
				if ( lhs instanceof SqmRoot ) {
					// For treated roots we need to add the type restriction predicate as conjunct
					// by registering the treat into tableGroupEntityNameUses.
					// Joins don't need the restriction as it will be embedded into
					// the joined table group itself by #pruneTableGroupJoins
					final var tableGroup = getFromClauseIndex().findTableGroup( wrappedPath.getNavigablePath() );
					registerEntityNameUsage( tableGroup, EntityNameUse.TREAT, treatTarget.getTypeName(), false );
				}
				return expression;
			}
			final var basicPath = (BasicValuedPathInterpretation<?>) expression;
			final var tableGroup = basicPath.getTableGroup();
			final var elementTableGroup =
					tableGroup instanceof PluralTableGroup pluralTableGroup
							? pluralTableGroup.getElementTableGroup()
							: tableGroup;
			if ( elementTableGroup == null ) {
				// The element of a basic collection is stored in the collection table,
				// so its column is never shared between subclasses
				return expression;
			}
			final var persister = (EntityPersister) elementTableGroup.getModelPart().getPartMappingType();
			// Only need a case expression around the basic valued path for the parent treat expression
			// if the column of the basic valued path is shared between subclasses
			if ( persister.isSharedColumn( basicPath.getColumnReference().getColumnExpression() ) ) {
				return createCaseExpression( wrappedPath, (EntityDomainType<?>) treatTarget, expression );
			}
		}
		return expression;
	}

	private Expression createCaseExpression(SqmPath<?> lhs, EntityDomainType<?> treatTarget, Expression expression) {
		final var treatTypeRestriction = createTreatTypeRestriction( lhs, treatTarget );
		if ( treatTypeRestriction == null ) {
			return expression;
		}
		else {
			final var mappingModelExpressible = (BasicValuedMapping) expression.getExpressionType();
			final List<CaseSearchedExpression.WhenFragment> whenFragments = new ArrayList<>( 1 );
			whenFragments.add(
					new CaseSearchedExpression.WhenFragment(
							treatTypeRestriction,
							expression
					)
			);
			return new CaseSearchedExpression(
					mappingModelExpressible,
					whenFragments,
					null
			);
		}
	}

	private Predicate consumeConjunctTreatTypeRestrictions() {
		return consumeConjunctTreatTypeRestrictions( tableGroupEntityNameUses );
	}

	private Predicate consumeConjunctTreatTypeRestrictions(Map<TableGroup, Map<String, EntityNameUse>> conjunctTreatUsages) {
		if ( conjunctTreatUsages == null || conjunctTreatUsages.isEmpty() ) {
			return null;
		}
		Predicate predicate = null;
		for ( var entry : conjunctTreatUsages.entrySet() ) {
			predicate = combinePredicates(
					predicate,
					consumeConjunctTreatTypeRestriction( entry.getKey(), entry.getValue() )
			);
		}
		return predicate;
	}

	private Predicate consumeConjunctTreatTypeRestriction(TableGroup tableGroup, Map<String, EntityNameUse> usage) {
		final var modelPart = tableGroup.getModelPart();
		final Set<String> typeNames;
		final EntityMappingType entityMapping;
		final EmbeddableMappingType embeddableMapping;
		if ( modelPart instanceof PluralAttributeMapping pluralAttributeMapping ) {
			entityMapping = (EntityMappingType) pluralAttributeMapping.getElementDescriptor().getPartMappingType();
			embeddableMapping = null;
		}
		else if ( modelPart instanceof EntityValuedModelPart entityValuedModelPart ) {
			entityMapping = entityValuedModelPart.getEntityMappingType();
			embeddableMapping = null;
		}
		else if ( modelPart instanceof EmbeddableValuedModelPart embeddableValuedModelPart ) {
			embeddableMapping = embeddableValuedModelPart.getEmbeddableTypeDescriptor();
			entityMapping = null;
		}
		else {
			throw new IllegalStateException( "Unrecognized model part for treated table group: " + tableGroup );
		}

		final DiscriminatorPathInterpretation<?> typeExpression;
		if ( entityMapping != null ) {
			typeNames = determineEntityNamesForTreatTypeRestriction( entityMapping, usage );
			if ( typeNames.isEmpty() ) {
				return null;
			}
			typeExpression = new DiscriminatorPathInterpretation<>(
					tableGroup.getNavigablePath().append( DISCRIMINATOR_ROLE_NAME ),
					entityMapping,
					tableGroup,
					this
			);
			registerTypeUsage( tableGroup );
		}
		else {
			assert embeddableMapping != null;
			typeNames = determineEmbeddableNamesForTreatTypeRestriction( embeddableMapping, usage );
			if ( typeNames.isEmpty() ) {
				return null;
			}
			typeExpression = new DiscriminatorPathInterpretation<>(
					tableGroup.getNavigablePath().append( DISCRIMINATOR_ROLE_NAME ),
					embeddableMapping.getDiscriminatorMapping(),
					tableGroup,
					this
			);
		}

		// We need to check if this is a treated left or full join, which case we should
		// allow null discriminator values to maintain correct semantics
		final var join = getParentTableGroupJoin( tableGroup );
		final boolean allowNulls = join != null
				&& ( join.getJoinType() == SqlAstJoinType.LEFT
						|| join.getJoinType() == SqlAstJoinType.FULL );
		return createTreatTypeRestriction(
				typeExpression,
				typeNames,
				allowNulls,
				entityMapping != null
		);
	}

	private TableGroupJoin getParentTableGroupJoin(TableGroup tableGroup) {
		final var parentNavigablePath = tableGroup.getNavigablePath().getParent();
		if ( parentNavigablePath != null ) {
			final var parentTableGroup = getFromClauseIndex().findTableGroup( parentNavigablePath );
			if ( parentTableGroup instanceof PluralTableGroup ) {
				return getParentTableGroupJoin( parentTableGroup );
			}
			else if ( parentTableGroup != null ) {
				return parentTableGroup.findTableGroupJoin( tableGroup );
			}
		}
		return null;
	}

	private Set<String> determineEntityNamesForTreatTypeRestriction(
			EntityMappingType partMappingType,
			Map<String, EntityNameUse> entityNameUses) {
		final Set<String> entityNameUsesSet = new HashSet<>( entityNameUses.size() );
		for ( var entry : entityNameUses.entrySet() ) {
			if ( entry.getValue() != EntityNameUse.PROJECTION ) {
				entityNameUsesSet.add( entry.getKey() );
			}
		}

		if ( entityNameUsesSet.containsAll( partMappingType.getSubclassEntityNames() ) ) {
			// No need to create a restriction if all subclasses are used
			return emptySet();
		}
		if ( entityNameUses.containsValue( EntityNameUse.FILTER ) ) {
			// If the conjunct contains FILTER uses we can omit the treat type restriction
			return emptySet();
		}
		final String partEntityName = partMappingType.getEntityName();
		final String baseEntityNameToAdd;
		if ( entityNameUsesSet.contains( partEntityName ) ) {
			baseEntityNameToAdd = partMappingType.isAbstract() ? null : partEntityName;
			if ( entityNameUses.size() == 1 ) {
				return emptySet();
			}
		}
		else {
			baseEntityNameToAdd = null;
		}
		final Set<String> entityNames = new HashSet<>( entityNameUsesSet.size() );
		for ( var entityNameUse : entityNameUses.entrySet() ) {
			if ( entityNameUse.getValue() == EntityNameUse.TREAT ) {
				final String entityName = entityNameUse.getKey();
				final var entityDescriptor =
						getMappingMetamodel()
								.findEntityDescriptor( entityName );
				if ( !entityDescriptor.isAbstract() ) {
					entityNames.add( entityDescriptor.getEntityName() );
				}
				for ( var subMappingType : entityDescriptor.getSubMappingTypes() ) {
					if ( !subMappingType.isAbstract() ) {
						entityNames.add( subMappingType.getEntityName() );
					}
				}
			}
		}
		do {
			entityNames.remove( partEntityName );
			partMappingType = partMappingType.getSuperMappingType();
		} while ( partMappingType != null );
		if ( !entityNames.isEmpty() && baseEntityNameToAdd != null ) {
			entityNames.add( baseEntityNameToAdd );
		}
		return entityNames;
	}

	private Predicate createDiscriminatedAssociationTreatTypeRestriction(
			TableGroup tableGroup,
			ModelPart modelPart,
			EntityDomainType<?> treatTarget) {
		final var associationModelPart = resolveDiscriminatedAssociationModelPart( modelPart );
		if ( associationModelPart == null ) {
			return null;
		}

		final var entityDescriptor =
				domainModel.findEntityDescriptor( treatTarget.getHibernateEntityName() );
		final var entityNames =
				entityDescriptor.isPolymorphic()
						? entityDescriptor.getSubclassEntityNames()
						: Set.of( entityDescriptor.getEntityName() );
		final var discriminatorMapping = associationModelPart.getDiscriminatorMapping();
		final var tableReference =
				tableGroup.resolveTableReference( null,
						discriminatorMapping.getContainingTableExpression() );
		final var discriminatorColumn = new ColumnReference( tableReference, discriminatorMapping );
		if ( entityNames.size() == 1 ) {
			return new ComparisonPredicate(
					discriminatorColumn,
					ComparisonOperator.EQUAL,
					discriminatorValueLiteral( discriminatorMapping,
							entityNames.iterator().next() )
			);
		}
		else {
			final List<Expression> typeLiterals = new ArrayList<>( entityNames.size() );
			for ( String entityName : entityNames ) {
				typeLiterals.add( discriminatorValueLiteral( discriminatorMapping, entityName ) );
			}
			return new InListPredicate( discriminatorColumn, typeLiterals );
		}
	}

	private static @Nonnull QueryLiteral<Object> discriminatorValueLiteral(
			DiscriminatorMapping discriminatorMapping, String entityName) {
		return new QueryLiteral<>(
				discriminatorMapping.getValueConverter()
						.getDetailsForEntityName( entityName ).getValue(),
				discriminatorMapping
		);
	}

	private DiscriminatedAssociationModelPart resolveDiscriminatedAssociationModelPart(ModelPart modelPart) {
		if ( modelPart instanceof DiscriminatedAssociationModelPart associationModelPart ) {
			return associationModelPart;
		}
		else if ( modelPart instanceof PluralAttributeMapping pluralAttributeMapping
				&& pluralAttributeMapping.getElementDescriptor()
						instanceof DiscriminatedAssociationModelPart associationModelPart ) {
			return associationModelPart;
		}
		else {
			return null;
		}
	}

	private Set<String> determineEmbeddableNamesForTreatTypeRestriction(
			EmbeddableMappingType embeddableMappingType,
			Map<String, EntityNameUse> entityNameUses) {
		final var embeddableDomainType =
				getJpaMetamodel()
						.embeddable( embeddableMappingType.getJavaType().getJavaTypeClass() );
		final Set<String> entityNameUsesSet = new HashSet<>( entityNameUses.keySet() );
		ManagedDomainType<?> superType = embeddableDomainType;
		while ( superType != null ) {
			entityNameUsesSet.remove( superType.getTypeName() );
			superType = superType.getSuperType();
		}
		return entityNameUsesSet;
	}

	private Predicate createTreatTypeRestriction(SqmPath<?> lhs, EntityDomainType<?> treatTarget) {
		final var entityDescriptor =
				domainModel.findEntityDescriptor( treatTarget.getHibernateEntityName() );
		final var nodeType = lhs.getNodeType();
		final boolean polymorphic = entityDescriptor.isPolymorphic();
		if ( nodeType instanceof AnyMappingDomainType<?>
				&& SqmExpressionHelper.get( lhs, DISCRIMINATOR_ROLE_NAME )
						instanceof AnyDiscriminatorSqmPath<?> ) {
			return createTreatTypeRestriction(
					lhs,
					polymorphic
							? entityDescriptor.getSubclassEntityNames()
							: Set.of( entityDescriptor.getEntityName() )
			);
		}
		else if ( polymorphic && nodeType != treatTarget ) {
			return createTreatTypeRestriction( lhs,
					entityDescriptor.getSubclassEntityNames() );
		}
		else {
			return null;
		}
	}

	private Predicate createTreatTypeRestriction(SqmPath<?> lhs, Set<String> subclassEntityNames) {
		// Do what visitSelfInterpretingSqmPath does, except for calling preparingReusablePath
		// as that would register a type usage for the table group that we don't want here
		final var discriminatorSqmPath =
				(DiscriminatorSqmPath<?>)
						SqmExpressionHelper.get( lhs, DISCRIMINATOR_ROLE_NAME );
		registerTypeUsage( discriminatorSqmPath );
		return createTreatTypeRestriction(
				discriminatorSqmPath instanceof AnyDiscriminatorSqmPath<?> anyDiscriminatorSqmPath
						? AnyDiscriminatorPathInterpretation.from( anyDiscriminatorSqmPath, this )
						: DiscriminatorPathInterpretation.from( discriminatorSqmPath, this ),
				subclassEntityNames,
				false,
				true
		);
	}

	private Predicate createTreatTypeRestriction(
			PathInterpretation<?> typeExpression,
			Set<String> subtypeNames,
			boolean allowNulls,
			boolean entity) {
		final Predicate discriminatorPredicate;
		if ( subtypeNames.size() == 1 ) {
			discriminatorPredicate = new ComparisonPredicate(
					typeExpression,
					ComparisonOperator.EQUAL,
					getTypeLiteral( typeExpression, subtypeNames.iterator().next(), entity )
			);
		}
		else {
			final List<Expression> typeLiterals = new ArrayList<>( subtypeNames.size() );
			for ( String subtypeName : subtypeNames ) {
				typeLiterals.add( getTypeLiteral( typeExpression, subtypeName, entity ) );
			}
			discriminatorPredicate = new InListPredicate( typeExpression, typeLiterals );
		}
		if ( allowNulls ) {
			return new Junction(
					Junction.Nature.DISJUNCTION,
					List.of( discriminatorPredicate, new NullnessPredicate( typeExpression ) ),
					getBooleanType()
			);
		}
		return discriminatorPredicate;
	}

	private Expression getTypeLiteral(PathInterpretation<?> typeExpression, String typeName, boolean entity) {
		if ( entity ) {
			if ( typeExpression instanceof AnyDiscriminatorPathInterpretation<?> ) {
				final var discriminatorMapping = (DiscriminatorMapping) typeExpression.getExpressionType();
				return new QueryLiteral<>(
						discriminatorMapping.getValueConverter()
								.getDetailsForEntityName( typeName )
								.getValue(),
						discriminatorMapping
				);
			}
			else {
				return new EntityTypeLiteral( domainModel.findEntityDescriptor( typeName ) );
			}
		}
		else {
			return new EmbeddableTypeLiteral(
					getJpaMetamodel().embeddable( typeName ),
					(BasicType<?>)
							typeExpression.getExpressionType()
									.getSingleJdbcMapping()
			);
		}
	}

	private MappingModelExpressible<?> resolveInferredType() {
		final var inferableTypeAccess = inferrableTypeAccessStack.getCurrent();
		if ( inTypeInference || inferableTypeAccess == null ) {
			return null;
		}
		else {
			inTypeInference = true;
			final var inferredType = inferableTypeAccess.get();
			inTypeInference = false;
			return inferredType;
		}
	}

	@Override
	public boolean isInTypeInference() {
		return inImpliedResultTypeInference || inTypeInference;
	}

	@Override
	public MappingModelExpressible<?> resolveFunctionImpliedReturnType() {
		if ( inImpliedResultTypeInference || inTypeInference
				|| functionImpliedResultTypeAccess == null ) {
			return null;
		}
		else {
			inImpliedResultTypeInference = true;
			final var inferredType = functionImpliedResultTypeAccess.get();
			inImpliedResultTypeInference = false;
			return inferredType;
		}
	}

	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// General expressions

	@Override
	public Expression visitLiteral(SqmLiteral<?> literal) {
		if ( literal instanceof SqmLiteralNull<?> sqmLiteralNull ) {
			return nullLiteral( sqmLiteralNull );
		}
		else {
			final var inferableExpressible = getInferredValueMapping();
			if ( inferableExpressible instanceof DiscriminatorMapping discriminatorMapping ) {
				return entityTypeLiteral( literal, discriminatorMapping );
			}
			else if ( inferableExpressible instanceof BasicValuedMapping basicValuedMapping ) {
				final var valueConverter = basicValuedMapping.getJdbcMapping().getValueConverter();
				if ( valueConverter != null ) {
					return queryLiteral( literal, basicValuedMapping, valueConverter );
				}
			}

			final var expressible = literalExpressible( literal, inferableExpressible );
			if ( expressible instanceof EntityIdentifierMapping identifierMapping
					//TODO: remove test against impl class EntityTypeImpl
					&& literal.getNodeType() instanceof EntityTypeImpl ) {
				return new QueryLiteral<>(
						identifierMapping.getIdentifier( literal.getLiteralValue() ),
						(BasicValuedMapping) expressible
				);
			}
			else if ( expressible instanceof BasicValuedMapping mapping ) {
				return new QueryLiteral<>( literal.getLiteralValue(), mapping );
			}
			// Handling other values might seem unnecessary, but with JPA Criteria it is totally possible to have such literals
			else if ( expressible instanceof EmbeddableValuedModelPart ) {
				return sqlTuple( expressible, literal.getLiteralValue() );
			}
			else if ( expressible instanceof EntityValuedModelPart entityValuedModelPart ) {
				return associationLiteral( literal, entityValuedModelPart );
			}
			else {
				final var nodeType = (BasicSqmPathSource<?>) literal.getNodeType();
				final BasicType<?> basicType;
				if ( nodeType == null ) {
					assert literal.getJavaType().isEnum();
					//noinspection unchecked,rawtypes
					basicType = createEnumType( (Class<Enum>) literal.getJavaType() );
				}
				else {
					basicType = getTypeConfiguration().getBasicTypeRegistry()
							.getRegisteredType( nodeType.getPathType().getTypeName() );
				}
				return new QueryLiteral<>( literal.getLiteralValue(), basicType );
			}
		}
	}

	private MappingModelExpressible<?> literalExpressible
			(SqmLiteral<?> literal, MappingModelExpressible<?> inferableExpressible) {
		final var localExpressible =
				resolveMappingModelExpressible(
						literal,
						getMappingMetamodel(),
						getFromClauseAccess() == null
								? null
								: getFromClauseAccess()::findTableGroup
				);
		if ( localExpressible == null ) {
			return getElementExpressible( inferableExpressible );
		}
		else {
			final var elementExpressible = getElementExpressible( localExpressible );
			return elementExpressible instanceof BasicType basicType
					? resolveSqlTypeIndicators( this, basicType, literal.getJavaTypeDescriptor() )
					: elementExpressible;
		}
	}

	private Expression nullLiteral(SqmLiteralNull<?> literal) {
		final var inferredType = resolveInferredType();
		final var mappingModelExpressible =
				inferredType == null
						? determineCurrentExpressible( literal )
						: inferredType;
		if ( mappingModelExpressible instanceof BasicValuedMapping basicValuedMapping ) {
			return new QueryLiteral<>( null, basicValuedMapping );
		}
		else {
			// When selecting a literal null entity type, we should simply return a single null object
			return nullLiteral( mappingModelExpressible instanceof EntityMappingType ? null : mappingModelExpressible );
		}
	}

	private Expression nullLiteral(MappingModelExpressible<?> mappingModelExpressible) {
		final var keyExpressible = getKeyExpressible( mappingModelExpressible );
		if ( keyExpressible == null ) {
			// treat Void as the bottom type, the class of null
			return new QueryLiteral<>( null, BottomType.INSTANCE );
		}
		else {
			final List<Expression> expressions = new ArrayList<>( keyExpressible.getJdbcTypeCount() );
			if ( keyExpressible instanceof ModelPart modelPart ) {
				// Use the selectable mappings as BasicValuedMapping if possible to retain column definition info for possible casts
				modelPart.forEachSelectable(
						(index, selectableMapping) -> expressions.add(
								new QueryLiteral<>(
										null,
										selectableMapping instanceof BasicValuedMapping
												? (BasicValuedMapping) selectableMapping
												: (BasicValuedMapping) selectableMapping.getJdbcMapping()
								)
						)
				);
			}
			else {
				keyExpressible.forEachJdbcType(
						(index, jdbcMapping) -> expressions.add(
								new QueryLiteral<>( null, (BasicValuedMapping) jdbcMapping )
						)
				);
			}
			return new SqlTuple( expressions, mappingModelExpressible );
		}
	}

	private static Expression associationLiteral(SqmLiteral<?> literal, EntityValuedModelPart entityValuedModelPart) {
		final Object associationKey;
		final ModelPart associationKeyPart;
		if ( entityValuedModelPart instanceof EntityAssociationMapping association ) {
			final var foreignKeyDescriptor = association.getForeignKeyDescriptor();
			if ( association.getSideNature() == ForeignKeyDescriptor.Nature.TARGET ) {
				// If the association is the target, we must use the identifier of the EntityMappingType
				final var associatedEntityMappingType = association.getAssociatedEntityMappingType();
				associationKey =
						associatedEntityMappingType.getIdentifierMapping()
								.getIdentifier( literal.getLiteralValue() );
				associationKeyPart = associatedEntityMappingType.getIdentifierMapping();
			}
			else {
				associationKey = foreignKeyDescriptor.getAssociationKeyFromSide(
						literal.getLiteralValue(),
						association.getSideNature().inverse(),
						null
				);
				associationKeyPart = foreignKeyDescriptor.getPart( association.getSideNature() );
			}
		}
		else {
			final var identifierMapping =
					entityValuedModelPart.getEntityMappingType().getIdentifierMapping();
			associationKeyPart = identifierMapping;
			associationKey = identifierMapping.getIdentifier( literal.getLiteralValue() );
		}

		return associationKeyPart instanceof BasicValuedMapping basicValuedMapping
				? new QueryLiteral<>( associationKey, basicValuedMapping )
				: sqlTuple( associationKeyPart, associationKey );
	}

	private static SqlTuple sqlTuple(MappingModelExpressible<?> associationKeyPart, Object associationKey) {
		final List<Expression> list = new ArrayList<>( associationKeyPart.getJdbcTypeCount() );
		associationKeyPart.forEachJdbcValue(
				associationKey,
				list,
				null,
				(selectionIndex, expressions, noop, value, jdbcMapping)
						-> expressions.add( new QueryLiteral<>( value, (BasicValuedMapping) jdbcMapping ) ),
				null
		);
		return new SqlTuple( list, associationKeyPart );
	}

	private QueryLiteral<Object> queryLiteral(
			SqmLiteral<?> literal, BasicValuedMapping basicValuedMapping, BasicValueConverter<?,?> converter) {
		return new QueryLiteral<>( sqlLiteralValue( converter, literal.getLiteralValue() ), basicValuedMapping );
	}

	private Object sqlLiteralValue(BasicValueConverter<?,?> valueConverter, Object value) {
		// For converted query literals, we support both, the domain and relational java type
		if ( value == null || valueConverter.getDomainJavaType().isInstance( value ) ) {
			return toRelationalValue( valueConverter, value );
		}
		else if ( valueConverter.getRelationalJavaType().isInstance( value ) ) {
			return value;
		}
		else if ( Character.class.isAssignableFrom( valueConverter.getRelationalJavaType().getJavaTypeClass() )
				&& value instanceof CharSequence charSequence && charSequence.length() == 1 ) {
			return charSequence.charAt( 0 );
		}
		// In HQL, number literals might not match the relational java type exactly,
		// so we allow coercion between the number types
		else if ( Number.class.isAssignableFrom( valueConverter.getRelationalJavaType().getJavaTypeClass() )
				&& value instanceof Number ) {
			return valueConverter.getRelationalJavaType().coerce( value );
		}
		else {
			throw new SemanticException(
					String.format(
							Locale.ROOT,
							"Literal type '%s' did not match domain type '%s' nor converted type '%s'",
							value.getClass(),
							valueConverter.getDomainJavaType().getJavaTypeClass().getName(),
							valueConverter.getRelationalJavaType().getJavaTypeClass().getName()
					), (String) null
			);
		}
	}

	private static <D> Object toRelationalValue(BasicValueConverter<D, ?> valueConverter, Object value) {
		return valueConverter.toRelationalValue( valueConverter.getDomainJavaType().cast( value ) );
	}

	private <E> EntityTypeLiteral entityTypeLiteral(SqmLiteral<E> literal, DiscriminatorMapping inferableExpressible) {
		final E literalValue = literal.getLiteralValue();
		final var entityDescriptor =
				literalValue instanceof Class<?> clazz
						? getMappingMetamodel().findEntityDescriptor( clazz )
						: discriminatorValueDetails( inferableExpressible.getValueConverter(), literalValue )
								.getIndicatedEntity().getEntityPersister();
		return new EntityTypeLiteral( entityDescriptor );
	}

	private <E> DiscriminatorValueDetails discriminatorValueDetails(
			DiscriminatorConverter<?, E> valueConverter, Object literalValue) {
		if ( valueConverter.getDomainJavaType().isInstance( literalValue ) ) {
			return valueConverter.getDetailsForDiscriminatorValue( literalValue );
		}
		else {
			final E relationalForm;
			if ( valueConverter.getRelationalJavaType().isInstance( literalValue ) ) {
				relationalForm = valueConverter.getRelationalJavaType().cast( literalValue );
			}
			else {
				// Special case when passing the discriminator value as, for example,
				// a string literal, but the expected relational type is Character.
				// In this case, we use wrap to transform the value to the correct type.
				relationalForm =
						valueConverter.getRelationalJavaType()
								.wrap( literalValue, creationContext.getWrapperOptions() );
			}
			return valueConverter.getDetailsForRelationalForm( relationalForm );
		}
	}

	@Override
	public <N extends Number> Expression visitHqlNumericLiteral(SqmHqlNumericLiteral<N> numericLiteral) {
		final var inferredExpressible = (BasicValuedMapping) getInferredValueMapping();
		final var expressible =
				inferredExpressible == null
						? (BasicValuedMapping) determineCurrentExpressible( numericLiteral )
						: inferredExpressible;
		final var jdbcMapping = expressible.getJdbcMapping();
		return jdbcMapping.getValueConverter() != null
				// special case where we need to parse the value in order to apply the conversion
				? convertedUnparsedNumericLiteral( numericLiteral, expressible )
				: unparsedNumericLiteral( numericLiteral, jdbcMapping );
	}

	private static <N extends Number> UnparsedNumericLiteral<Number> unparsedNumericLiteral(
			SqmHqlNumericLiteral<N> numericLiteral, JdbcMapping jdbcMapping) {
		return new UnparsedNumericLiteral<>(
				numericLiteral.getUnparsedLiteralValue(),
				numericLiteral.getTypeCategory(),
				jdbcMapping
		);
	}

	private <N extends Number> Expression convertedUnparsedNumericLiteral(
			SqmHqlNumericLiteral<N> numericLiteral,
			BasicValuedMapping expressible) {
		final var valueConverter = expressible.getJdbcMapping().getValueConverter();
		assert valueConverter != null;
		final Number parsedValue =
				numericLiteral.getTypeCategory()
						.parseLiteralValue( numericLiteral.getUnparsedLiteralValue() );
		return new QueryLiteral<>( sqlLiteralValue( valueConverter, parsedValue ), expressible );
	}

	private MappingModelExpressible<?> getKeyExpressible(JdbcMappingContainer mappingModelExpressible) {
		return mappingModelExpressible instanceof EntityAssociationMapping entityAssociationMapping
				? entityAssociationMapping.getKeyTargetMatchPart()
				: (MappingModelExpressible<?>) mappingModelExpressible;
	}

	private <U> MappingModelExpressible<U> getElementExpressible(MappingModelExpressible<U> mappingModelExpressible) {
		return mappingModelExpressible instanceof PluralAttributeMapping pluralAttributeMapping
				? pluralAttributeMapping.getElementDescriptor()
				: mappingModelExpressible;
	}

	@Override
	public Map<SqmParameter<?>, List<List<JdbcParameter>>> getJdbcParamsBySqmParam() {
		return jdbcParamsBySqmParam;
	}

	@Override
	public Expression visitNamedParameterExpression(SqmNamedParameter<?> expression) {
		return consumeSqmParameter( expression );
	}

	protected Expression consumeSqmParameter(
			SqmParameter<?> sqmParameter,
			MappingModelExpressible<?> valueMapping,
			BiConsumer<Integer, JdbcParameter> jdbcParameterConsumer) {
		final List<JdbcParameter> jdbcParametersForSqm = new ArrayList<>();

		resolveSqmParameter(
				sqmParameter,
				valueMapping,
				(index, jdbcParameter) -> {
					jdbcParameterConsumer.accept( index, jdbcParameter );
					jdbcParametersForSqm.add( jdbcParameter );
				}
		);

		this.jdbcParameters.addParameters( jdbcParametersForSqm );
		this.jdbcParamsBySqmParam
				.computeIfAbsent( sqmParameter, k -> new ArrayList<>( 1 ) )
				.add( jdbcParametersForSqm );

		final var queryParameter = parameterMapping.getQueryParameter( sqmParameter );
		final QueryParameterBinding binding = domainParameterBindings.getBinding( queryParameter );
		binding.setType( valueMapping );
		return new SqmParameterInterpretation( jdbcParametersForSqm, valueMapping, queryParameter );
	}

	protected Expression consumeSqmParameter(SqmParameter<?> sqmParameter) {
		if ( sqmParameter.allowMultiValuedBinding() ) {
			final var domainParam = parameterMapping.getQueryParameter( sqmParameter );
			final var domainParamBinding = domainParameterBindings.getBinding( domainParam );
			return !domainParamBinding.isMultiValued()
					? consumeSingleSqmParameter( sqmParameter )
					: expandParameter( sqmParameter, domainParamBinding, domainParam );
		}
		else {
			return consumeSingleSqmParameter( sqmParameter );
		}
	}

	private SqlTuple expandParameter(SqmParameter<?> sqmParameter, QueryParameterBinding<?> domainParamBinding, QueryParameterImplementor<?> domainParam) {
		final var bindValues = domainParamBinding.getBindValues();
		final List<Expression> expressions = new ArrayList<>( bindValues.size() );
		boolean first = true;
		for ( Object bindValue : bindValues ) {
			final SqmParameter<?> sqmParamToConsume;
			// for each bind value create an "expansion"
			if ( first ) {
				sqmParamToConsume = sqmParameter;
				first = false;
			}
			else {
				sqmParamToConsume = sqmParameter.copy();
				parameterMapping.addExpansion( domainParam, sqmParameter, sqmParamToConsume );
			}
			expressions.add( consumeSingleSqmParameter( sqmParamToConsume ) );
		}
		return new SqlTuple( expressions, null );
	}

	protected Expression consumeSingleSqmParameter(SqmParameter<?> sqmParameter) {
		return consumeSqmParameter( sqmParameter, determineValueMapping( sqmParameter ), (integer, jdbcParameter) -> {} );
	}

	@Override
	public MappingModelExpressible<?> determineValueMapping(SqmExpression<?> sqmExpression) {
		return determineValueMapping( sqmExpression, fromClauseIndexStack.getCurrent() );
	}

	private MappingModelExpressible<?> determineValueMapping(SqmExpression<?> sqmExpression, FromClauseIndex fromClauseIndex) {
		if ( sqmExpression instanceof SqmParameter<?> ) {
			return determineValueMapping( getSqmParameter( sqmExpression ) );
		}

		if ( sqmExpression instanceof SqmPath ) {
//			LOG.tracef( "Determining mapping-model type for SqmPath: %s ", sqmExpression );
			final var mappingModelExpressible =
					resolveMappingModelExpressible( sqmExpression, domainModel,
							fromClauseIndex::findTableGroup );
			if ( sqmExpression instanceof SqmJoin<?, ?> sqmJoin ) {
				final var modelPart = mappingModelExpressible instanceof PluralAttributeMapping pluralAttributeMapping
						? pluralAttributeMapping.getElementDescriptor()
						: mappingModelExpressible;
				if ( modelPart instanceof ManyToManyCollectionPart collectionPart
						&& !isFkOptimizationAllowed( sqmJoin, collectionPart ) ) {
					// Both operands must use the identifier when the join semantics rule out the collection FK.
					return collectionPart.getAssociatedEntityMappingType();
				}
			}
			if ( mappingModelExpressible != null ) {
				return mappingModelExpressible;
			}
		}

		if ( sqmExpression instanceof SqmBooleanExpressionPredicate expressionPredicate ) {
			return determineValueMapping( expressionPredicate.getBooleanExpression(), fromClauseIndex );
		}

		// The model type of an enum literal is always inferred
		if ( sqmExpression instanceof SqmEnumLiteral<?> ) {
			final var mappingModelExpressible = resolveInferredType();
			if ( mappingModelExpressible != null ) {
				return mappingModelExpressible;
			}
		}

		if ( sqmExpression instanceof SqmSubQuery<?> subquery ) {
			final var selectClause = subquery.getQuerySpec().getSelectClause();
			final var selections = selectClause.getSelections();
			if ( selections.size() == 1 ) {
				final var subQuerySelection = selections.get( 0 );
				if ( subQuerySelection.getSelectableNode() instanceof SqmExpression<?> expression ) {
					return determineValueMapping( expression, fromClauseIndex );
				}
				else {
					final var selectionNodeType = subQuerySelection.getNodeType();
					if ( selectionNodeType != null ) {
						final var expressible =
								domainModel.resolveMappingExpressible( selectionNodeType,
										this::findTableGroupByPath );
						if ( expressible != null ) {
							return expressible;
						}
						else {
							try {
								final var mappingModelExpressible = resolveInferredType();
								if ( mappingModelExpressible != null ) {
									return mappingModelExpressible;
								}
							}
							catch (Exception ignore) {
								return null;
							}
						}
					}
				}
			}
		}

		if ( sqmExpression instanceof SelfRenderingSqmFunction<?> selfRenderingSqmFunction ) {
			final var returnableType = selfRenderingSqmFunction.resolveResultType( this );
			return domainModel.resolveMappingExpressible(
					getCreationContext().resolveExpressible( returnableType ),
					this::findTableGroupByPath
			);
		}

		if ( sqmExpression instanceof SqmBinaryArithmetic<?> binaryArithmetic ) {
			if ( binaryArithmetic.getNodeType() == null ) {
				final var lhs = determineValueMapping( binaryArithmetic.getLeftHandOperand() );
				final var rhs = determineValueMapping( binaryArithmetic.getRightHandOperand() );
				// This cast should be fine since the result of this will be a BasicType
				return (MappingModelExpressible<?>) getTypeConfiguration().resolveArithmeticType(
						// These casts should be safe, since the only JdbcMapping is BasicType
						// which also implements SqmExpressible
						lhs == null ? null : (SqmBindableType<?>) lhs.getSingleJdbcMapping(),
						rhs == null ? null : (SqmBindableType<?>) rhs.getSingleJdbcMapping()
				);
			}
		}

//		LOG.tracef( "Determining mapping-model type for generalized SqmExpression: %s", sqmExpression );
		final var nodeType = sqmExpression.getNodeType();
		if ( nodeType == null ) {
			// We can't determine the type of the expression
			return null;
		}

		if ( nodeType instanceof EmbeddedSqmPathSource<?>
				&& sqmExpression instanceof SqmBinaryArithmetic<?> binaryArithmetic ) {
			final var lhs = binaryArithmetic.getLeftHandOperand();
			if ( lhs.getNodeType() == nodeType ) {
				return determineValueMapping( lhs, fromClauseIndex );
			}
			final var rhs = binaryArithmetic.getRightHandOperand();
			if ( rhs.getNodeType() == nodeType ) {
				return determineValueMapping( rhs, fromClauseIndex );
			}
		}


		final var valueMapping =
				domainModel.resolveMappingExpressible( nodeType, fromClauseIndex::getTableGroup );

		if ( valueMapping == null ) {
			final var mappingModelExpressible = resolveInferredType();
			if ( mappingModelExpressible != null ) {
				return mappingModelExpressible;
			}
		}

		if ( valueMapping == null ) {
			// For literals, it is totally possible that we can't figure out a mapping type
			if ( sqmExpression instanceof SqmLiteral<?> ) {
				return null;
			}
			throw new ConversionException( "Could not determine ValueMapping for SqmExpression: " + sqmExpression );
		}

		return valueMapping;
	}

	protected MappingModelExpressible<?> getInferredValueMapping() {
		final var inferredMapping = resolveInferredType();
		if ( inferredMapping != null ) {
			if ( inferredMapping instanceof PluralAttributeMapping pluralAttributeMapping ) {
				return pluralAttributeMapping.getElementDescriptor();
			}
			if ( inferredMapping instanceof TupleMappingModelExpressible tuple ) {
				final var elementExpressible =
						tuple.findComponentMappingModelExpressible( CollectionPart.Nature.ELEMENT.getName() );
				return elementExpressible == null ? inferredMapping : elementExpressible;
			}
			else if ( !( inferredMapping instanceof JavaObjectType ) ) {
				// Never report back the "object type" as inferred type and instead rely on the value type
				return inferredMapping;
			}
		}
		return null;
	}

	protected MappingModelExpressible<?> determineValueMapping(SqmParameter<?> sqmParameter) {
//		LOG.tracef( "Determining mapping-model type for SqmParameter: %s", sqmParameter );
		final var queryParameter = parameterMapping.getQueryParameter( sqmParameter );
		final var binding = domainParameterBindings.getBinding( queryParameter );
		final boolean bindingTypeExplicit = binding.getExplicitTemporalPrecision() != null;
		BindableType<?> paramType = binding.getBindType();
		if ( paramType == null ) {
			paramType = queryParameter.getHibernateType();
			if ( paramType == null ) {
				paramType = sqmParameter.getAnticipatedType();
			}
//			bindingTypeExplicit = false;
		}
//		else {
//			bindingTypeExplicit = binding.getExplicitTemporalPrecision() != null;
//		}
		final var mapping = determineValueMapping( sqmParameter, paramType, bindingTypeExplicit );
		if ( hasOpaqueComparison( mapping ) ) {
			// An opaque comparison supplies its own binder. If the parameter is shared
			// with a plain column, use that column's mapping for the shared binding.
			final var inferred = getInferredValueMapping();
			// The binding may already have been reset to NullType by conflicting mappings.
			final var other = hasOpaqueComparison( inferred )
					? sqmParameterMappingModelTypes.get( sqmParameter )
					: inferred;
			if ( other instanceof SelectableMapping column
					&& column.getValueTransformer() == null
					&& column.getJdbcMapping().getValueConverter() == null ) {
				return other;
			}
		}
		return mapping;
	}

	private static boolean hasOpaqueComparison(@Nullable MappingModelExpressible<?> mapping) {
		return mapping instanceof SelectableMapping column
			&& column.getValueTransformer() instanceof OpaqueColumnValueTransformer opaque
			&& opaque.getEqualityComparison() != null;
	}

	private MappingModelExpressible<?> determineValueMapping
			(SqmParameter<?> sqmParameter, @Nullable BindableType<?> paramType, boolean bindingTypeExplicit) {
		if ( paramType == null ) {
			final var inferredValueMapping = getInferredValueMapping();
			if ( inferredValueMapping != null ) {
				return resolveInferredValueMappingForParameter( inferredValueMapping );
			}
			// Handle plain enum java type specially
			return sqmParameter.getJavaTypeDescriptor() instanceof EnumJavaType<?> enumJavaType
					? createEnumType( enumJavaType.getJavaTypeClass() )
					// Default to the Object type
					: basicType( Object.class );
		}
		else if ( paramType instanceof MappingModelExpressible<?> paramModelType ) {
			final var inferredValueMapping = getInferredValueMapping();
			// Prefer the model part type instead of the bind type if possible as the model part type contains size information
			if ( inferredValueMapping instanceof ModelPart inferredModelPart ) {
				final var paramJavaType = ((SqmBindableType<?>) paramType).getExpressibleJavaType();
				// Only use the inferred mapping as parameter type when the JavaType accepts values of the bind type
				if ( ( paramJavaType.getJavaTypeClass() == Object.class
						|| inferredModelPart.getJavaType() == paramJavaType
						|| inferredModelPart.getJavaType().isWider( paramJavaType ) )
						// and the bind type is not explicit or the bind type has the same JDBC type
						&& ( !bindingTypeExplicit || canUseInferredType( paramModelType, inferredValueMapping ) ) ) {
					return resolveInferredValueMappingForParameter( inferredValueMapping );
				}
			}
			return paramModelType;
		}
		else if ( sqmParameter.getAnticipatedType() == null ) {
			// this should indicate the condition that the user query did not define an
			// explicit type in regard to this parameter.  Here we should prefer the
			// inferrable type and fallback to resolving the binding type
			final var inferredValueMapping = getInferredValueMapping();
			if ( inferredValueMapping != null ) {
				return resolveInferredValueMappingForParameter( inferredValueMapping );
			}
		}
		else if ( paramType instanceof EntityDomainType || paramType instanceof AnyMappingDomainType ) {
			// In JPA Criteria, it is possible to define a parameter of an entity type,
			// but that should infer the mapping type from context,
			// otherwise this would default to binding the PK which might be wrong
			final var inferredValueMapping = getInferredValueMapping();
			if ( inferredValueMapping != null ) {
				return resolveInferredValueMappingForParameter( inferredValueMapping );
			}
		}
		return determineValueMapping( sqmParameter, paramType );
	}

	private MappingModelExpressible<?> determineValueMapping(SqmParameter<?> sqmParameter, BindableType<?> paramType) {
		final var paramSqmType = creationContext.resolveExpressible( paramType );
		if ( paramSqmType instanceof SqmPath<?> sqmPath ) {
			final var modelPart = determineValueMapping( sqmPath );
			if ( modelPart instanceof EmbeddableValuedModelPart embeddedPart ) {
				final var inferredValueMapping = getInferredValueMapping();
				if ( inferredValueMapping instanceof EmbeddableValuedModelPart inferredPart
						&& inferredPart.getJavaType().getJavaTypeClass() == embeddedPart.getJavaType().getJavaTypeClass() ) {
					// An anticipated path is shared; the current occurrence may use another representation.
					return inferredPart;
				}
			}
			if ( modelPart instanceof PluralAttributeMapping pluralAttributeMapping ) {
				return resolveInferredValueMappingForParameter( pluralAttributeMapping.getElementDescriptor() );
			}
			return modelPart;
		}
		else if ( paramSqmType instanceof BasicValuedMapping basicValuedMapping ) {
			return basicValuedMapping;
		}
		else if ( paramSqmType instanceof CompositeSqmPathSource || paramSqmType instanceof EmbeddableDomainType<?> ) {
			// Try to infer the value mapping since the other side apparently is a path source
			final var inferredValueMapping = getInferredValueMapping();
			if ( inferredValueMapping != null ) {
				return resolveInferredValueMappingForParameter( inferredValueMapping );
			}
			else {
				throw new UnsupportedOperationException( "Support for embedded-valued parameters not yet implemented" );
			}
		}
		else if ( paramSqmType instanceof AnyDiscriminatorSqmPathSource<?> anyDiscriminatorSqmPathSource ) {
			return (MappingModelExpressible<?>) anyDiscriminatorSqmPathSource.getPathType();
		}
		else if ( paramSqmType instanceof SqmPathSource<?> || paramSqmType instanceof BasicDomainType<?> ) {
			// Try to infer the value mapping since the other side apparently is a path source
			final var inferredMapping = resolveInferredType();
			if ( inferredMapping instanceof PluralAttributeMapping pluralAttributeMapping ) {
				return resolveInferredValueMappingForParameter( pluralAttributeMapping.getElementDescriptor() );
			}
			else if ( inferredMapping != null && !( inferredMapping instanceof JavaObjectType ) ) {
				// Do not report back the "object type" as inferred type and instead try to rely on the paramSqmType.getExpressibleJavaType()
				return resolveInferredValueMappingForParameter( inferredMapping );
			}
			else {
				final var parameterJavaType = paramSqmType.getExpressibleJavaType().getJavaTypeClass();
				final var basicTypeForJavaType =
						getTypeConfiguration()
								.getBasicTypeForJavaType( parameterJavaType );
				if ( basicTypeForJavaType != null ) {
					return basicTypeForJavaType;
				}
				else {
					if ( paramSqmType instanceof EntityDomainType<?> entityDomainType ) {
						return resolveEntityPersister( entityDomainType );
					}
					else if ( paramSqmType instanceof SingularAttribute<?, ?> singularAttribute ) {
						if ( singularAttribute.getType() instanceof EntityDomainType<?> entityDomainType ) {
							return resolveEntityPersister( entityDomainType );
						}
					}
					// inferredMapping is null or JavaObjectType and we cannot deduct the type
					return inferredMapping;
				}
			}
		}
		else {
			throw new ConversionException( "Could not determine ValueMapping for SqmParameter: " + sqmParameter );
		}
	}

	private static boolean canUseInferredType(MappingModelExpressible<?> bindType, MappingModelExpressible<?> inferredType) {
		if ( inferredType.getJdbcTypeCount() != 1 ) {
			// The inferred type is an embeddable or entity with embeddable id, which is more concrete
			return true;
		}
		final var bindJdbcType = bindType.getSingleJdbcMapping().getJdbcType();
		final var inferredJdbcType = inferredType.getSingleJdbcMapping().getJdbcType();
		// If the bind type has a different JDBC type, we prefer that over the inferred type.
		return bindJdbcType == inferredJdbcType
			|| bindJdbcType instanceof ArrayJdbcType bindArrayType
				&& inferredJdbcType instanceof ArrayJdbcType inferredArrayType
				&& bindArrayType.getElementJdbcType() == inferredArrayType.getElementJdbcType();
	}

	private MappingModelExpressible<?> resolveInferredValueMappingForParameter(MappingModelExpressible<?> inferredValueMapping) {
		if ( inferredValueMapping instanceof PluralAttributeMapping pluralAttributeMapping ) {
			// For parameters, we resolve to the element descriptor
			inferredValueMapping = pluralAttributeMapping.getElementDescriptor();
		}
		if ( inferredValueMapping instanceof EntityCollectionPart entityCollectionPart ) {
			// For parameters, we resolve to the entity mapping type to bind the primary key
			return entityCollectionPart.getAssociatedEntityMappingType();
		}
		return inferredValueMapping;
	}

	private void resolveSqmParameter(
			SqmParameter<?> expression,
			MappingModelExpressible<?> valueMapping,
			BiConsumer<Integer,JdbcParameter> jdbcParameterConsumer) {
		sqmParameterMappingModelTypes.put( expression, valueMapping );
		final var jdbcParams = jdbcParamsBySqmParam.get( expression );
		final var entityKey = entityParameterKey( valueMapping );
		if ( entityKey != null ) {
			final int parameterId = entityParameterId( valueMapping, jdbcParams );
			entityKey.forEachSelectable( (index, selectable) -> jdbcParameterConsumer.accept( index,
					new EntityKeyJdbcParameter( selectable, parameterId + index, valueMapping ) ) );
			return;
		}
		final var aggregateMapping = valueMapping instanceof EmbeddableValuedModelPart embedded
				? embedded.getEmbeddableTypeDescriptor().getAggregateMapping()
				: null;
		final int parameterId = valueMapping instanceof EmbeddableValuedModelPart
				? embeddableParameterId( aggregateMapping == null ? valueMapping : aggregateMapping.getJdbcMapping(), jdbcParams )
				: jdbcParams == null
						? jdbcParameters.getJdbcParameters().size()
						: castNonNull( jdbcParams.get( 0 ).get( 0 ).getParameterId() );
		if ( aggregateMapping != null ) {
			jdbcParameterConsumer.accept( 0, new SqlTypedMappingJdbcParameter( aggregateMapping, parameterId ) );
		}
		else if ( valueMapping instanceof SelectableMappings selectableMappings ) {
			selectableMappings.forEachSelectable(
					(index, selectableMapping)
							-> jdbcParameterConsumer.accept( index,
									new SqlTypedMappingJdbcParameter( selectableMapping, parameterId + index ) )
			);
		}
		else if ( valueMapping instanceof SelectableMapping selectableMapping ) {
			jdbcParameterConsumer.accept( 0,
					new SqlTypedMappingJdbcParameter( selectableMapping, parameterId ) );
		}
		else {
			final var sqlTypedMapping = sqlTypedMapping( expression, valueMapping );
			if ( sqlTypedMapping == null ) {
				if ( valueMapping == null ) {
					throw new ConversionException(
							"Could not determine neither the SqlTypedMapping nor the Bindable value for SqmParameter: " + expression );
				}
				valueMapping.forEachJdbcType(
						(index, jdbcMapping) -> jdbcParameterConsumer.accept(
								index,
								new JdbcParameterImpl( jdbcMapping, parameterId + index )
						)
				);
			}
			else {
				jdbcParameterConsumer.accept( 0,
						new SqlTypedMappingJdbcParameter( sqlTypedMapping, parameterId ) );
			}
		}
	}

	private int embeddableParameterId(JdbcMappingContainer mapping, List<List<JdbcParameter>> occurrences) {
		if ( occurrences != null ) {
			for ( var occurrence : occurrences ) {
				if ( occurrence.size() == mapping.getJdbcTypeCount() ) {
					int i = 0;
					while ( i < occurrence.size()
							&& occurrence.get( i ).getExpressionType().getSingleJdbcMapping() == mapping.getJdbcMapping( i ) ) {
						i++;
					}
					if ( i == occurrence.size() ) {
						return castNonNull( occurrence.get( 0 ).getParameterId() );
					}
				}
			}
		}
		return jdbcParameters.getJdbcParameters().size();
	}

	// Dialects with numbered parameter markers may reuse a marker only for the same key.
	private int entityParameterId(MappingModelExpressible<?> mapping, List<List<JdbcParameter>> occurrences) {
		if ( occurrences != null ) {
			for ( var occurrence : occurrences ) {
				final var parameter = occurrence.get( 0 );
				if ( parameter.getEntityMapping() == mapping ) {
					return castNonNull( parameter.getParameterId() );
				}
			}
		}
		return jdbcParameters.getJdbcParameters().size();
	}

	private SqlTypedMapping sqlTypedMapping(SqmParameter<?> expression, Bindable bindable) {
		if ( bindable instanceof BasicType<?> basicType) {
			final int sqlTypeCode = basicType.getJdbcType().getDdlTypeCode();
			if ( sqlTypeCode == SqlTypes.NUMERIC || sqlTypeCode == SqlTypes.DECIMAL ) {
				// For numeric and decimal parameter types we must determine the precision/scale of the value.
				// When we need to cast the parameter later, it is necessary to know the size to avoid truncation.
				final var binding = domainParameterBindings.getBinding(
						parameterMapping.getQueryParameter( expression )
				);
				return sqlTypedMapping( binding, basicType );
			}
		}
		return null;
	}

	private static SqlTypedMapping sqlTypedMapping(QueryParameterBinding<?> binding, BasicType<?> bindable) {
		final Object bindValue;
		if ( binding.isMultiValued() ) {
			final var bindValues = binding.getBindValues();
			bindValue = bindValues.isEmpty() ? null : bindValues.iterator().next();
		}
		else {
			bindValue = binding.getBindValue();
		}
		return bindValue != null ? precision( bindable, bindValue ) : null;
	}

	private static SqlTypedMappingImpl precision(BasicType<?> bindable, Object bindValue) {
		if ( bindValue instanceof BigInteger bigInteger ) {
			final int precision =
					bindValue.toString().length()
						- ( bigInteger.signum() < 0 ? 1 : 0 );
			return new SqlTypedMappingImpl(
					null,
					null,
					precision,
					0,
					null,
					bindable.getJdbcMapping()
			);
		}
		else if ( bindValue instanceof BigDecimal bigDecimal ) {
			return new SqlTypedMappingImpl(
					null,
					null,
					bigDecimal.precision(),
					bigDecimal.scale(),
					null,
					bindable.getJdbcMapping()
			);
		}
		else {
			return null;
		}
	}

	private static @Nullable ValuedModelPart entityParameterKey(MappingModelExpressible<?> valueMapping) {
		if ( valueMapping instanceof EntityAssociationMapping mapping ) {
			return mapping.getForeignKeyDescriptor().getPart( mapping.getSideNature() );
		}
		else if ( valueMapping instanceof EntityMappingType entityMappingType ) {
			return entityMappingType.getIdentifierMapping();
		}
		else {
			return null;
		}
	}

	@Override
	public Object visitPositionalParameterExpression(SqmPositionalParameter<?> expression) {
		return consumeSqmParameter( expression );
	}

	@Override
	public Object visitJpaCriteriaParameter(JpaCriteriaParameter<?> expression) {
		return consumeSqmParameter( getSqmParameter( expression ) );
	}

	private SqmParameter<?> getSqmParameter(SqmExpression<?> parameter) {
		if ( parameter instanceof JpaCriteriaParameter<?> ) {
			return getSqmParameter( (JpaCriteriaParameter<?>) parameter );
		}
		else if ( parameter instanceof SqmParameter<?> ) {
			return (SqmParameter<?>) parameter;
		}
		return null;
	}

	private SqmParameter<?> getSqmParameter(JpaCriteriaParameter<?> expression) {
		if ( jpaCriteriaParamResolutions == null ) {
			throw new IllegalStateException( "No JpaCriteriaParameter resolutions registered" );
		}

		final var supplier = jpaCriteriaParamResolutions.get( expression );
		if ( supplier == null ) {
			throw new IllegalStateException( "Criteria parameter [" + expression + "] not known to be a parameter of the processing tree" );
		}
		return supplier;
	}

	@Override
	public Object visitTuple(SqmTuple<?> sqmTuple) {
		final var groupedExpressions = sqmTuple.getGroupedExpressions();
		final int size = groupedExpressions.size();
		final List<Expression> expressions = new ArrayList<>( size );
		if ( resolveInferredType() instanceof ValueMapping valueMapping
				&& valueMapping.getMappedType() instanceof EmbeddableMappingType embeddableMappingType ) {
			for ( int i = 0; i < size; i++ ) {
				final var attributeMapping = embeddableMappingType.getAttributeMapping( i );
				inferrableTypeAccessStack.push( () -> attributeMapping );
				try {
					expressions.add( (Expression) groupedExpressions.get( i ).accept( this ) );
				}
				finally {
					inferrableTypeAccessStack.pop();
				}
			}
		}
		else {
			try {
				inferrableTypeAccessStack.push( () -> null );
				for ( int i = 0; i < size; i++ ) {
					expressions.add( (Expression) groupedExpressions.get( i ).accept( this ) );
				}
			}
			finally {
				inferrableTypeAccessStack.pop();
			}
		}
		return new SqlTuple( expressions, tupleValueMapping( sqmTuple ) );
	}

	private MappingModelExpressible<?> tupleValueMapping(SqmTuple<?> sqmTuple) {
		final var inferredType = resolveInferredType();
		if ( inferredType != null ) {
			return inferredType;
		}
		else if ( sqmTuple.getExpressible() instanceof MappingModelExpressible<?> modelExpressible ) {
			return modelExpressible;
		}
		else {
			return null;
		}
	}

	@Override
	public Object visitCollation(SqmCollation sqmCollation) {
		return new Collation( sqmCollation.getLiteralValue() );
	}

	@Override
	public Expression visitFunction(SqmFunction<?> sqmFunction) {
		final boolean oldInNestedContext = inNestedContext;
		inNestedContext = true;
		final var oldFunctionImpliedResultTypeAccess = functionImpliedResultTypeAccess;
		functionImpliedResultTypeAccess = inferrableTypeAccessStack.getCurrent();
		inferrableTypeAccessStack.push( () -> null );
		try {
			final var expression = sqmFunction.convertToSqlAst( this );
			if ( sqmFunction.getFunctionDescriptor().isPredicate()
					&& expression instanceof SelfRenderingExpression selfRenderingExpression) {
				final var booleanType = getBooleanType();
				return new CaseSearchedExpression(
						booleanType,
						List.of(
								new CaseSearchedExpression.WhenFragment(
										new SelfRenderingPredicate( selfRenderingExpression ),
										new QueryLiteral<>( true, booleanType )
								)
						),
						new QueryLiteral<>( false, booleanType )
				);
			}
			return expression;
		}
		finally {
			inferrableTypeAccessStack.pop();
			functionImpliedResultTypeAccess = oldFunctionImpliedResultTypeAccess;
			inNestedContext = oldInNestedContext;
		}
	}

	@Override
	public FunctionTableGroup visitSetReturningFunction(SqmSetReturningFunction<?> sqmFunction) {
		throw new UnsupportedOperationException("Should be handled by #consumeFromClauseRoot");
	}

	@Override
	public void registerQueryTransformer(QueryTransformer transformer) {
		queryTransformers.getCurrent().add( transformer );
	}

	@Override
	public Star visitStar(SqmStar sqmStar) {
		return new Star();
	}

	@Override
	public Object visitOver(SqmOver<?> over) {
		currentClauseStack.push( Clause.OVER );
		final var expression = (Expression) visitWithRequiredResult( over.getExpression() );
		final var window = over.getWindow();
		final List<Expression> partitions = new ArrayList<>( window.getPartitions().size() );
		for ( var partition : window.getPartitions() ) {
			partitions.add( (Expression) partition.accept( this ) );
		}
		final List<SortSpecification> orderList = new ArrayList<>( window.getOrderList().size() );
		for ( var sortSpecification : window.getOrderList() ) {
			orderList.add( visitSortSpecification( sortSpecification ) );
		}
		final var startExpression = window.getStartExpression();
		final var endExpression = window.getEndExpression();
		final Over<Object> overExpression = new Over<>(
				expression,
				partitions,
				orderList,
				window.getMode(),
				window.getStartKind(),
				startExpression == null
						? null
						: (Expression) startExpression.accept( this ),
				window.getEndKind(),
				endExpression == null
						? null
						: (Expression) endExpression.accept( this ),
				window.getExclusion()
		);
		currentClauseStack.pop();
		return overExpression;
	}

	@Override
	public Object visitDistinct(SqmDistinct<?> sqmDistinct) {
		return new Distinct( (Expression) visitWithRequiredResult( sqmDistinct.getExpression() ) );
	}

	@Override
	public Object visitOverflow(SqmOverflow<?> sqmOverflow) {
		final var fillerExpression = sqmOverflow.getFillerExpression();
		return new Overflow(
				(Expression) visitWithRequiredResult( sqmOverflow.getSeparatorExpression() ),
				fillerExpression == null
						? null
						: (Expression) fillerExpression.accept( this ),
				sqmOverflow.isWithCount()
		);
	}

	@Override
	public Object visitTrimSpecification(SqmTrimSpecification specification) {
		return new TrimSpecification( specification.getSpecification() );
	}

	@Override
	public Object visitCastTarget(SqmCastTarget<?> target) {
		var targetType = (BasicValuedMapping) target.getType();
		if ( targetType instanceof BasicType basicType ) {
			targetType = resolveSqlTypeIndicators( this, basicType, target.getNodeJavaType() );
		}
		if ( targetType instanceof BasicPluralType<?, ?>
				&& target.getLength() != null
				&& target.getScale() == null ) {
			// Assume that the given length is the array length
			return new CastTarget(
					targetType.getJdbcMapping(),
					null,
					target.getLength().intValue(),
					null,
					null
			);
		}
		else {
			return new CastTarget(
					targetType.getJdbcMapping(),
					target.getLength(),
					target.getPrecision(),
					target.getScale()
			);
		}
	}

	@Override
	public Object visitExtractUnit(SqmExtractUnit<?> unit) {
		return new ExtractUnit(
				unit.getUnit(),
				(BasicValuedMapping) unit.getType()
		);
	}

	@Override
	public Object visitDurationUnit(SqmDurationUnit<?> unit) {
		return new DurationUnit(
				unit.getUnit(),
				(BasicValuedMapping) unit.getType()
		);
	}

	@Override
	public Object visitFormat(SqmFormat sqmFormat) {
		return new Format( sqmFormat.getLiteralValue() );
	}

	@Override
	public Object visitCoalesce(SqmCoalesce<?> sqmCoalesce) {
		final var queryEngine = getSessionFactory().getQueryEngine();
		final var coalesce = getSqmFunctionRegistry()
				.findFunctionDescriptor( "coalesce" )
				.generateSqmExpression( sqmCoalesce.getArguments(), null, queryEngine );
		return visitWithRequiredResult( coalesce );
	}

	@Override
	public Object visitUnaryOperationExpression(SqmUnaryOperation<?> expression) {
		return new UnaryOperation(
				interpret( expression.getOperation() ),
				toSqlExpression( visitWithRequiredResult( expression.getOperand() ) ),
				getExpressionType( expression )
		);
	}

	private UnaryArithmeticOperator interpret(UnaryArithmeticOperator operator) {
		return operator;
	}

	@Override
	public Object visitBinaryArithmeticExpression(SqmBinaryArithmetic<?> expression) {
		final var leftOperand = expression.getLeftHandOperand();
		final var rightOperand = expression.getRightHandOperand();

		// Need to infer the operand types here first to decide how to transform the expression
		final var fromClauseIndex = fromClauseIndexStack.getCurrent();
		inferrableTypeAccessStack.push( () -> determineValueMapping( rightOperand, fromClauseIndex ) );
		final var leftOperandType = determineValueMapping( leftOperand );
		inferrableTypeAccessStack.pop();
		inferrableTypeAccessStack.push( () -> determineValueMapping( leftOperand, fromClauseIndex ) );
		final var rightOperandType = determineValueMapping( rightOperand );
		inferrableTypeAccessStack.pop();

		final boolean durationToRight = isDuration( rightOperand.getNodeType() );
		final var temporalTypeToLeft = getSqlTemporalType( leftOperandType );
		final var temporalTypeToRight = getSqlTemporalType( rightOperandType );
		final boolean temporalTypeSomewhereToLeft = adjustedTimestamp != null || temporalTypeToLeft != null;

		if ( temporalTypeToLeft != null && durationToRight ) {
			if ( adjustmentScale != null || negativeAdjustment ) {
				//we can't distribute a scale over a date/timestamp
				throw new SemanticException( "Scalar multiplication of temporal value", (String) null );
			}
		}

		if ( durationToRight && temporalTypeSomewhereToLeft ) {
			return transformDurationArithmetic( expression );
		}
		else if ( temporalTypeToLeft != null && temporalTypeToRight != null ) {
			return transformDatetimeArithmetic( expression );
		}
		else {
			// Infer one operand type through the other
			inferrableTypeAccessStack.push( () -> determineValueMapping( rightOperand, fromClauseIndex ) );
			final var lhs = toSqlExpression( visitWithRequiredResult( leftOperand ) );
			inferrableTypeAccessStack.pop();
			inferrableTypeAccessStack.push( () -> determineValueMapping( leftOperand, fromClauseIndex ) );
			final var rhs = toSqlExpression( visitWithRequiredResult( rightOperand ) );
			inferrableTypeAccessStack.pop();

			if ( durationToRight && appliedByUnit != null ) {
				return new BinaryArithmeticExpression(
						lhs,
						expression.getOperator(),
						rhs,
						//after distributing the 'by unit' operator
						//we always get a Long value back
						(BasicValuedMapping) appliedByUnit.getNodeType()
				);
			}
			else {
				return new BinaryArithmeticExpression(
						lhs,
						expression.getOperator(),
						rhs,
						getExpressionType( expression )
				);
			}
		}
	}

	private BasicValuedMapping getExpressionType(SqmExpression<?> expression) {
		final var nodeType = expression.getNodeType();
		if ( nodeType == null ) {
			return JavaObjectType.INSTANCE;
		}
		else if ( nodeType instanceof BasicValuedMapping basicValuedMapping ) {
			return basicValuedMapping;
		}
		else if ( nodeType.getSqmType() instanceof BasicValuedMapping basicValuedMapping ) {
			return basicValuedMapping;
		}
		else {
			return getTypeConfiguration().getBasicTypeForJavaType(
					nodeType.getExpressibleJavaType().getJavaTypeClass()
			);
		}
	}

	private Expression toSqlExpression(Object value) {
		return (Expression) value;
	}

	private Object transformDurationArithmetic(SqmBinaryArithmetic<?> expression) {
		final var operator = expression.getOperator();
		final var leftHandOperand = expression.getLeftHandOperand();
		final var rightHandOperand = expression.getRightHandOperand();
		final var lhs = SqmExpressionHelper.getActualExpression( leftHandOperand );
		final var rhs = SqmExpressionHelper.getActualExpression( rightHandOperand );
		final var fromClauseIndex = fromClauseIndexStack.getCurrent();

		// we have a date or timestamp somewhere to
		// the right of us, so we need to restructure
		// the expression tree
		switch ( operator ) {
			case ADD:
			case SUBTRACT:
				// the only legal binary operations involving
				// a duration with a date or timestamp are
				// addition and subtraction with the duration
				// on the right and the date or timestamp on
				// the left, producing a date or timestamp
				//
				// ts + d or ts - d
				//
				// the only legal binary operations involving
				// two durations are addition and subtraction,
				// producing a duration
				//
				// d1 + d2

				// re-express addition of non-leaf duration
				// expressions to a date or timestamp as
				// addition of leaf durations to a date or
				// timestamp
				// ts + x * (d1 + d2) => (ts + x * d1) + x * d2
				// ts - x * (d1 + d2) => (ts - x * d1) - x * d2
				// ts + x * (d1 - d2) => (ts + x * d1) - x * d2
				// ts - x * (d1 - d2) => (ts - x * d1) + x * d2

				final var timestamp = adjustedTimestamp;
				final var timestampType = adjustedTimestampType;
				inferrableTypeAccessStack.push( () -> determineValueMapping( rhs, fromClauseIndex ) );
				adjustedTimestamp = toSqlExpression( visitWithRequiredResult( lhs ) );
				inferrableTypeAccessStack.pop();
				final var type = adjustedTimestamp.getExpressionType();
				if ( type instanceof SqmExpressible<?> sqmExpressible ) {
					adjustedTimestampType = sqmExpressible;
				}
//				else if ( type instanceof ValueMapping valueMapping ) {
//					adjustedTimestampType = (SqmExpressible<?>) valueMapping.getMappedType();
//				}
				else {
					// else we know it has not been transformed
					adjustedTimestampType = lhs.getNodeType();
				}
				if ( operator == SUBTRACT ) {
					negativeAdjustment = !negativeAdjustment;
				}
				try {
					inferrableTypeAccessStack.push( () -> determineValueMapping( lhs, fromClauseIndex ) );
					final Object result = visitWithRequiredResult( rhs );
					if ( result instanceof SqlTupleContainer ) {
						return result;
					}
					final NavigablePath baseNavigablePath;
					final Object offset;
					if ( lhs != leftHandOperand ) {
						final var temporalPath = (SqmPath<?>) leftHandOperand;
						baseNavigablePath = temporalPath.getNavigablePath().getParent();
						offset = SqmExpressionHelper.get( temporalPath, ZONE_OFFSET_NAME ).accept( this );
					}
					else if ( rhs != rightHandOperand ) {
						final var temporalPath = (SqmPath<?>) rightHandOperand;
						baseNavigablePath = temporalPath.getNavigablePath().getParent();
						offset = SqmExpressionHelper.get( temporalPath, ZONE_OFFSET_NAME ).accept( this );
					}
					else {
						return result;
					}
					final var valueMapping =
							(EmbeddableValuedModelPart) determineValueMapping( expression );
					return new EmbeddableValuedExpression<>(
							baseNavigablePath,
							valueMapping,
							new SqlTuple( List.of( (Expression) result, (Expression) offset ), valueMapping )
					);
				}
				finally {
					inferrableTypeAccessStack.pop();
					if ( operator == SUBTRACT ) {
						negativeAdjustment = !negativeAdjustment;
					}
					adjustedTimestamp = timestamp;
					adjustedTimestampType = timestampType;
				}
			case MULTIPLY:
				// finally, we can multiply a duration on the
				// right by a scalar value on the left
				// scalar multiplication produces a duration
				// x * d

				// distribute scalar multiplication over the
				// terms, not forgetting the propagated scale
				// x * (d1 + d2) => x * d1 + x * d2
				// x * (d1 - d2) => x * d1 - x * d2
				// -x * (d1 + d2) => - x * d1 - x * d2
				// -x * (d1 - d2) => - x * d1 + x * d2
				inferrableTypeAccessStack.push( () -> determineValueMapping( rhs, fromClauseIndex ) );
				final Expression duration = toSqlExpression( visitWithRequiredResult( lhs ) );
				inferrableTypeAccessStack.pop();
				final Expression scale = adjustmentScale;
				final boolean negate = negativeAdjustment;
				adjustmentScale = applyScale( duration );
				negativeAdjustment = false; //was sucked into the scale
				try {
					inferrableTypeAccessStack.push( () -> determineValueMapping( lhs, fromClauseIndex ) );
					return visitWithRequiredResult( rhs );
				}
				finally {
					inferrableTypeAccessStack.pop();
					adjustmentScale = scale;
					negativeAdjustment = negate;
				}
			default:
				throw new SemanticException( "Illegal operator for a duration " + operator, (String) null );
		}
	}

	private Object transformDatetimeArithmetic(SqmBinaryArithmetic<?> expression) {
		final var operator = expression.getOperator();

		// the only kind of algebra we know how to
		// do on dates/timestamps is subtract them,
		// producing a duration - all other binary
		// operator expressions with two dates or
		// timestamps are ill-formed
		if ( operator != SUBTRACT ) {
			throw new SemanticException( "Illegal operator for temporal type: " + operator, (String) null );
		}

		// a difference between two dates or two
		// timestamps is a leaf duration, so we
		// must apply the scale, and the 'by unit'
		// ts1 - ts2

		final var lhs = SqmExpressionHelper.getActualExpression( expression.getLeftHandOperand() );
		final var rhs = SqmExpressionHelper.getActualExpression( expression.getRightHandOperand() );

		final var fromClauseIndex = fromClauseIndexStack.getCurrent();
		inferrableTypeAccessStack.push( () -> determineValueMapping( rhs, fromClauseIndex ) );
		final var left = getActualExpression( cleanly( () -> toSqlExpression( visitWithRequiredResult( lhs ) ) ) );
		inferrableTypeAccessStack.pop();
		inferrableTypeAccessStack.push( () -> determineValueMapping( lhs, fromClauseIndex ) );
		final var right = getActualExpression( cleanly( () -> toSqlExpression( visitWithRequiredResult( rhs ) ) ) );
		inferrableTypeAccessStack.pop();

		// The result of timestamp subtraction is always a `Duration`, unless a unit is applied
		// So use SECOND granularity with fractions as that is what the `DurationJavaType` expects
		final TemporalUnit baseUnit = NATIVE;
		final BasicType<Long> diffResultType = basicType( Long.class );

		if ( adjustedTimestamp != null ) {
			if ( appliedByUnit != null ) {
				throw new IllegalStateException();
			}
			// we're using the resulting duration to
			// adjust a date or timestamp on the left

			// baseUnit is the finest resolution for the
			// temporal type, so we must use it for both
			// the diff, and then the subsequent add

			final var unit = new DurationUnit( baseUnit, diffResultType );
			final var durationType = (BasicValuedMapping) expression.getNodeType();
			final var scaledMagnitude = applyScale(
					timestampdiff().expression(
							(ReturnableType<?>) expression.getNodeType(),
							durationType.getJdbcMapping().getJdbcType().isInterval() ? null : unit,
							right,
							left
					)
			);
			return timestampadd().expression(
					(ReturnableType<?>) adjustedTimestampType, //TODO should be adjustedTimestamp.getType()
					unit,
					scaledMagnitude,
					adjustedTimestamp
			);
		}
		else if ( appliedByUnit != null ) {
			// we're immediately converting the resulting
			// duration to a scalar in the given unit

			final var unit = (DurationUnit) visitWithRequiredResult( appliedByUnit.getUnit() );
			return applyScale( timestampdiff().expression( null, unit, right, left ) );
		}
		else {
			// a plain "bare" Duration
			final var unit = new DurationUnit( baseUnit, diffResultType );
			final var durationType = (BasicValuedMapping) expression.getNodeType();
			final var scaledMagnitude = applyScale(
					timestampdiff().expression(
							(ReturnableType<?>) expression.getNodeType(),
							durationType.getJdbcMapping().getJdbcType().isInterval() ? null : unit,
							right,
							left
					)
			);
			return new Duration( scaledMagnitude, baseUnit, durationType );
		}
	}

	private static Expression getActualExpression(Expression expression) {
		if ( expression.getExpressionType() instanceof EmbeddableValuedModelPart embeddableValuedModelPart ) {
			if ( JavaTypeHelper.isTemporal( embeddableValuedModelPart.getJavaType() ) ) {
				return ( (SqlTupleContainer) expression ).getSqlTuple().getExpressions().get( 0 );
			}
		}
		return expression;
	}

	private <J> BasicType<J> basicType(Class<J> javaType) {
		return getMappingMetamodel().getTypeConfiguration().getBasicTypeForJavaType( javaType );
	}

	private TimestampaddFunction timestampadd() {
		return (TimestampaddFunction)
				getCreationContext().getSqmFunctionRegistry()
						.findFunctionDescriptor( "timestampadd" );
	}

	private TimestampdiffFunction timestampdiff() {
		return (TimestampdiffFunction)
				getCreationContext().getSqmFunctionRegistry()
						.findFunctionDescriptor( "timestampdiff" );
	}

	private <X> X cleanly(Supplier<X> supplier) {
		final var byUnit = appliedByUnit;
		final var timestamp = adjustedTimestamp;
		final var timestampType = adjustedTimestampType;
		final var scale = adjustmentScale;
		final boolean negate = negativeAdjustment;
		adjustmentScale = null;
		negativeAdjustment = false;
		appliedByUnit = null;
		adjustedTimestamp = null;
		adjustedTimestampType = null;
		try {
			return supplier.get();
		}
		finally {
			appliedByUnit = byUnit;
			adjustedTimestamp = timestamp;
			adjustedTimestampType = timestampType;
			adjustmentScale = scale;
			negativeAdjustment = negate;
		}
	}

	Expression applyScale(Expression magnitude) {
		boolean negate = negativeAdjustment;

		if ( magnitude instanceof UnaryOperation unary ) {
			if ( unary.getOperator() == UNARY_MINUS ) {
				// if it's already negated, don't
				// wrap it in another unary minus,
				// just throw away the one we have
				// (OTOH, if it *is* negated, shift
				// the operator to left of scale)
				negate = !negate;
			}
			magnitude = unary.getOperand();
		}

		if ( adjustmentScale != null ) {
			if ( isOne( adjustmentScale ) ) {
				//no work to do
			}
			else {
				if ( isOne( magnitude ) ) {
					magnitude = adjustmentScale;
				}
				else {
					final var magnitudeType = (BasicValuedMapping) magnitude.getExpressionType();
					magnitude = new BinaryArithmeticExpression(
							adjustmentScale,
							MULTIPLY,
							magnitude,
							magnitudeType.getJdbcMapping().getJdbcType().isInterval()
									? magnitudeType
									: widestNumeric(
											(BasicValuedMapping)
													adjustmentScale.getExpressionType(),
											magnitudeType
									)
					);
				}
			}
		}

		if ( negate ) {
			magnitude = new UnaryOperation(
					UNARY_MINUS,
					magnitude,
					(BasicValuedMapping)
							magnitude.getExpressionType()
			);
		}

		return magnitude;
	}

	static boolean isOne(Expression scale) {
		return scale instanceof QueryLiteral<?> literal
			&& literal.getLiteralValue() instanceof Number number
			&& number.longValue() == 1L;
	}

	@Override
	public Object visitToDuration(SqmToDuration<?> toDuration) {
		//TODO: do we need to temporarily set appliedByUnit
		//      to null before we recurse down the tree?
		//      and what about scale?
		inferrableTypeAccessStack.push( () -> null );
		final var magnitude = toSqlExpression( visitWithRequiredResult( toDuration.getMagnitude() ) );
		inferrableTypeAccessStack.pop();
		final var unit = (DurationUnit) visitWithRequiredResult( toDuration.getUnit() );

		// let's start by applying the propagated scale
		// so we don't forget to do it in what follows
		final var scaledMagnitude = applyScale( magnitude );

		if ( adjustedTimestamp != null ) {
			// we're adding this literal duration to the
			// given date or timestamp, producing an
			// adjusted date or timestamp
			if ( appliedByUnit != null ) {
				throw new IllegalStateException();
			}
			return timestampadd().expression(
					(ReturnableType<?>) adjustedTimestampType, //TODO should be adjustedTimestamp.getType()
					unit, scaledMagnitude, adjustedTimestamp
			);
		}
		else {
			final var inferredValueMapping = getInferredValueMapping();
			final var durationType =
					inferredValueMapping != null
							? (BasicValuedMapping) inferredValueMapping
							: (BasicValuedMapping) toDuration.getNodeType();
			final var duration =
					scaledMagnitude.getExpressionType().getSingleJdbcMapping().getJdbcType().isInterval()
							? new Duration( extractEpoch( scaledMagnitude ), SECOND, durationType )
							: new Duration( scaledMagnitude, unit.getUnit(), durationType );

			if ( appliedByUnit != null ) {
				// we're applying the 'by unit' operator,
				// producing a literal scalar value in
				// the given unit
				final var appliedUnit = appliedByUnit.getUnit().getUnit();
				final var scalarType = (BasicValuedMapping) appliedByUnit.getNodeType();
				return new Conversion( duration, appliedUnit, scalarType );
			}
			else {
				// a "bare" Duration value (gets rendered as nanoseconds)
				return duration;
			}
		}
	}

	@Override
	public Object visitByUnit(SqmByUnit byUnit) {
		final var outer = appliedByUnit;
		appliedByUnit = byUnit;
		try {
			return visitWithRequiredResult( byUnit.getDuration() );
		}
		finally {
			appliedByUnit = outer;
		}
	}

	private BasicValuedMapping widestNumeric(BasicValuedMapping lhs, BasicValuedMapping rhs) {
		final var lhsCastType = lhs.getJdbcMapping().getJdbcType().getCastType();
		final var rhsCastType = rhs.getJdbcMapping().getJdbcType().getCastType();
		if ( lhsCastType == CastType.FIXED ) {
			return lhs;
		}
		else if ( rhsCastType == CastType.FIXED ) {
			return rhs;
		}
		else if ( lhsCastType == CastType.DOUBLE ) {
			return lhs;
		}
		else if ( rhsCastType == CastType.DOUBLE ) {
			return rhs;
		}
		else if ( lhsCastType == CastType.FLOAT ) {
			return lhs;
		}
		else if ( rhsCastType == CastType.FLOAT ) {
			return rhs;
		}
		else {
			return lhs;
		}
	}

	@Override
	@Nonnull
	public Object visitModifiedSubQueryExpression(SqmModifiedSubQueryExpression<?> expr) {
		return new ModifiedSubQueryExpression(
				visitSubQueryExpression( expr.getSubQuery() ),
				convert( expr.getModifier() )
		);
	}

	private ModifiedSubQueryExpression.Modifier convert(SqmModifiedSubQueryExpression.Modifier modifier) {
		return switch ( modifier ) {
			case ALL -> ModifiedSubQueryExpression.Modifier.ALL;
			case ANY -> ModifiedSubQueryExpression.Modifier.ANY;
			case SOME -> ModifiedSubQueryExpression.Modifier.SOME;
		};
	}

	@Override
	public SelectStatement visitSubQueryExpression(SqmSubQuery<?> sqmSubQuery) {
		// The only purpose for tracking the current join is to
		// Reset the current join for subqueries because in there, we won't add nested joins
		final var oldJoin = currentlyProcessingJoin;
		final var oldCteContainer = cteContainer;
		currentlyProcessingJoin = null;
		final var cteContainer = this.visitCteContainer( sqmSubQuery );
		final var queryPart = visitQueryPart( sqmSubQuery.getQueryPart() );
		currentlyProcessingJoin = oldJoin;
		this.cteContainer = oldCteContainer;
		return new SelectStatement( cteContainer, queryPart, emptyList() );
	}

	@Override
	public CaseSimpleExpression visitSimpleCaseExpression(SqmCaseSimple<?, ?> expression) {
		final List<CaseSimpleExpression.WhenFragment> whenFragments =
				new ArrayList<>( expression.getWhenFragments().size() );
		final var inferenceSupplier = inferrableTypeAccessStack.getCurrent();
		final boolean oldInNestedContext = inNestedContext;

		inNestedContext = true;
		inferrableTypeAccessStack.push(
				() -> {
					for ( var whenFragment : expression.getWhenFragments() ) {
						final var resolved = determineCurrentExpressible( whenFragment.getCheckValue() );
						if ( resolved != null ) {
							return resolved;
						}
					}
					return null;
				}
		);
		final var fixture = (Expression) visitWithRequiredResult( expression.getFixture() );
		final var fixtureType = (MappingModelExpressible<?>) fixture.getExpressionType();
		inferrableTypeAccessStack.pop();
		var resolved = determineCurrentExpressible( expression );
		Expression otherwise = null;
		for ( var whenFragment : expression.getWhenFragments() ) {
			inferrableTypeAccessStack.push( () -> fixtureType );
			final var checkValue = (Expression) visitWithRequiredResult( whenFragment.getCheckValue() );
			inferrableTypeAccessStack.pop();
			handleTypeInCaseExpression( fixture, checkValue );

			final MappingModelExpressible<?> alreadyKnown = resolved;
			inferrableTypeAccessStack.push(
					() -> alreadyKnown == null && inferenceSupplier != null ? inferenceSupplier.get() : alreadyKnown
			);
			final var resultExpression = (Expression) visitWithRequiredResult( whenFragment.getResult() );
			inferrableTypeAccessStack.pop();
			resolved = (MappingModelExpressible<?>) highestPrecedence( resolved, resultExpression.getExpressionType() );

			whenFragments.add( new CaseSimpleExpression.WhenFragment( checkValue, resultExpression ) );
		}

		if ( expression.getOtherwise() != null ) {
			final MappingModelExpressible<?> alreadyKnown = resolved;
			inferrableTypeAccessStack.push(
					() -> alreadyKnown == null && inferenceSupplier != null ? inferenceSupplier.get() : alreadyKnown
			);
			otherwise = (Expression) visitWithRequiredResult( expression.getOtherwise() );
			inferrableTypeAccessStack.pop();
			resolved = (MappingModelExpressible<?>) highestPrecedence( resolved, otherwise.getExpressionType() );
		}

		inNestedContext = oldInNestedContext;
		return new CaseSimpleExpression( resolved, fixture, whenFragments, otherwise );
	}

	private void handleTypeInCaseExpression(Expression fixture, Expression checkValue) {
		if ( fixture instanceof DiscriminatorPathInterpretation<?> typeExpression ) {
			final var tableGroup =
					getFromClauseIndex()
							.getTableGroup( typeExpression.getNavigablePath().getParent() );
			final var partMappingType = tableGroup.getModelPart().getPartMappingType();
			if ( partMappingType instanceof EntityMappingType entityMappingType ) {
				if ( entityMappingType.getDiscriminatorMapping().hasPhysicalColumn() ) {
					// If the entity type has a physical type column we only need to register an expression
					// usage for the root type to prevent pruning the table where the discriminator is found
					registerEntityNameUsage( tableGroup, EntityNameUse.EXPRESSION,
							entityMappingType.getRootEntityDescriptor().getEntityName() );
				}
				else if ( checkValue instanceof EntityTypeLiteral typeLiteral ) {
					// Register an expression type usage for the literal subtype to prevent pruning its table group
					registerEntityNameUsage( tableGroup, EntityNameUse.EXPRESSION,
							typeLiteral.getEntityTypeDescriptor().getEntityName() );
				}
				else {
					// We have to assume all types are possible and can't do optimizations
					registerEntityNameUsage( tableGroup, EntityNameUse.EXPRESSION,
							entityMappingType.getEntityName() );
					for ( var subMappingType : entityMappingType.getSubMappingTypes() ) {
						registerEntityNameUsage( tableGroup, EntityNameUse.EXPRESSION,
								subMappingType.getEntityName() );
					}
				}
			}
		}
	}

	@Override
	public CaseSearchedExpression visitSearchedCaseExpression(SqmCaseSearched<?> expression) {
		final List<CaseSearchedExpression.WhenFragment> whenFragments =
				new ArrayList<>( expression.getWhenFragments().size() );
		final var inferenceSupplier = inferrableTypeAccessStack.getCurrent();
		final boolean oldInNestedContext = inNestedContext;

		inNestedContext = true;
		var resolved = determineCurrentExpressible( expression );

		Expression otherwise = null;
		for ( var whenFragment : expression.getWhenFragments() ) {
			final var whenPredicate = visitNestedTopLevelPredicate( whenFragment.getPredicate() );
			final MappingModelExpressible<?> alreadyKnown = resolved;
			inferrableTypeAccessStack.push(
					() -> alreadyKnown == null && inferenceSupplier != null ? inferenceSupplier.get() : alreadyKnown
			);
			final var resultExpression = (Expression) visitWithRequiredResult( whenFragment.getResult() );
			inferrableTypeAccessStack.pop();
			resolved = (MappingModelExpressible<?>) highestPrecedence( resolved, resultExpression.getExpressionType() );

			whenFragments.add( new CaseSearchedExpression.WhenFragment( whenPredicate, resultExpression ) );
		}

		if ( expression.getOtherwise() != null ) {
			final MappingModelExpressible<?> alreadyKnown = resolved;
			inferrableTypeAccessStack.push(
					() -> alreadyKnown == null && inferenceSupplier != null ? inferenceSupplier.get() : alreadyKnown
			);
			otherwise = (Expression) visitWithRequiredResult( expression.getOtherwise() );
			inferrableTypeAccessStack.pop();
			resolved = (MappingModelExpressible<?>) highestPrecedence( resolved, otherwise.getExpressionType() );
		}

		inNestedContext = oldInNestedContext;
		return new CaseSearchedExpression( resolved, whenFragments, otherwise );
	}

	private MappingModelExpressible<?> determineCurrentExpressible(SqmTypedNode<?> expression) {
		return getMappingMetamodel()
				.resolveMappingExpressible( expression.getNodeType(), getFromClauseIndex()::findTableGroup );
	}

	private <X> X visitWithInferredType(SqmExpression<?> expression, SqmExpression<?> inferred) {
		final var fromClauseIndex = fromClauseIndexStack.getCurrent();
		inferrableTypeAccessStack.push( () -> determineValueMapping( inferred, fromClauseIndex ) );
		try {
			return (X) expression.accept( this );
		}
		finally {
			inferrableTypeAccessStack.pop();
		}
	}

	@Override
	public Object visitWithInferredType(
			SqmVisitableNode node,
			Supplier<MappingModelExpressible<?>> inferredTypeAccess) {
		inferrableTypeAccessStack.push( inferredTypeAccess );
		try {
			return node.accept( this );
		}
		finally {
			inferrableTypeAccessStack.pop();
		}
	}

	@Override
	public Object visitAny(SqmAny<?> sqmAny) {
		return new Any(
				visitSubQueryExpression( sqmAny.getSubquery() ),
				null //resolveMappingExpressible( sqmAny.getNodeType() )
		);
	}

	@Override
	public Object visitEvery(SqmEvery<?> sqmEvery) {
		return new Every(
				visitSubQueryExpression( sqmEvery.getSubquery() ),
				null //resolveMappingExpressible( sqmEvery.getNodeType() )
		);
	}

	@Override
	public Object visitSummarization(SqmSummarization<?> sqmSummarization) {
		final var groupingExpressions = sqmSummarization.getGroupings();
		final int size = groupingExpressions.size();
		final List<Expression> expressions = new ArrayList<>( size );
		for ( int i = 0; i < size; i++ ) {
			expressions.add( (Expression) groupingExpressions.get( i ).accept( this ) );
		}
		return new Summarization(
				getSummarizationKind( sqmSummarization.getKind() ),
				expressions
		);
	}

	private Summarization.Kind getSummarizationKind(SqmSummarization.Kind kind) {
		return switch ( kind ) {
			case CUBE -> Summarization.Kind.CUBE;
			case ROLLUP -> Summarization.Kind.ROLLUP;
		};
	}

	@Override
	public Expression visitEntityTypeLiteralExpression(SqmLiteralEntityType<?> sqmExpression) {
		final var mappingDescriptor =
				getMappingMetamodel()
						.getEntityDescriptor( sqmExpression.getNodeType().getHibernateEntityName() );
		return new EntityTypeLiteral( mappingDescriptor );
	}

	@Override
	public Object visitEmbeddableTypeLiteralExpression(SqmLiteralEmbeddableType<?> expression) {
		// The node type of literal embeddable types will either be the discriminator
		// type for polymorphic embeddables or the Class standard basic type
		return new EmbeddableTypeLiteral( expression.getEmbeddableDomainType(),
				(BasicType<?>) expression.getNodeType() );
	}

	@Override
	public Expression visitAnyDiscriminatorTypeValueExpression(SqmAnyDiscriminatorValue<?> expression) {
		final var domainType = expression.getDomainType();
		return new QueryLiteral<>(
				domainType.convertToRelationalValue( expression.getEntityValue().getJavaType() ),
				domainType
		);
	}

	@Override
	public Expression visitParameterizedEntityTypeExpression(SqmParameterizedEntityType<?> sqmExpression) {
		assert resolveInferredType() instanceof EntityDiscriminatorMapping;
		return (Expression) visitWithRequiredResult( sqmExpression.getDiscriminatorSource() );
	}

	@Override
	public Object visitEnumLiteral(SqmEnumLiteral<?> sqmEnumLiteral) {
		final var inferred = resolveInferredType();
		final var inferredType = inferredEnumType( inferred );
		if ( inferredType != null ) {
			return new QueryLiteral<>(
					inferredType.getJdbcMapping()
							.convertToRelationalValue( sqmEnumLiteral.getEnumValue() ),
					inferredType
			);
		}
		else {
			// This can only happen when selecting an enum literal,
			// in which case we default to ordinal encoding
			return queryLiteral( sqmEnumLiteral, getTypeConfiguration() );
		}
	}

	@Nullable
	private static SqlExpressible inferredEnumType(MappingModelExpressible<?> inferred) {
		if ( inferred instanceof PluralAttributeMapping pluralAttributeMapping ) {
			return pluralAttributeMapping.getElementDescriptor()
						instanceof BasicValuedCollectionPart basicValuedCollectionPart
					? basicValuedCollectionPart
					: null;
		}
		else if ( inferred instanceof BasicValuedMapping basicValuedMapping ) {
			return basicValuedMapping;
		}
		else {
			return null;
		}
	}

	private static <T extends Enum<T>> QueryLiteral<T> queryLiteral(
			SqmEnumLiteral<T> sqmEnumLiteral,
			TypeConfiguration typeConfiguration) {
		return new QueryLiteral<>(
				sqmEnumLiteral.getEnumValue(),
				new BasicTypeImpl<>(
						sqmEnumLiteral.getExpressibleJavaType(),
						typeConfiguration.getJdbcTypeRegistry()
								.getDescriptor( SqlTypes.SMALLINT )
				)
		);
	}

	@Override
	public Object visitFieldLiteral(SqmFieldLiteral<?> sqmFieldLiteral) {
		final var valueMapping = (BasicValuedMapping) determineValueMapping( sqmFieldLiteral );
		final Object value = sqmFieldLiteral.getValue();
		final var converter = valueMapping.getJdbcMapping().getValueConverter();
		return new QueryLiteral<>( converter != null ? sqlLiteralValue( converter, value ) : value, valueMapping );
	}

	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Predicates

	@Override
	public Predicate visitNestedTopLevelPredicate(SqmPredicate predicate) {
		final Map<TableGroup, Map<String, EntityNameUse>> originalConjunctTableGroupTreatUsages =
				tableGroupEntityNameUses.isEmpty()
						? null
						: new IdentityHashMap<>( tableGroupEntityNameUses );
		tableGroupEntityNameUses.clear();
		inferrableTypeAccessStack.push( this::getBooleanType );
		final var result = (Predicate) predicate.accept( this );
		inferrableTypeAccessStack.pop();
		final var finalPredicate = combinePredicates( result, consumeConjunctTreatTypeRestrictions() );
		if ( originalConjunctTableGroupTreatUsages != null ) {
			for ( var entry : originalConjunctTableGroupTreatUsages.entrySet() ) {
				final var entityNameUses =
						tableGroupEntityNameUses.putIfAbsent( entry.getKey(), entry.getValue() );
				if ( entityNameUses != null && entityNameUses != entry.getValue() ) {
					for ( var useEntry : entry.getValue().entrySet() ) {
						final var currentUseKind = entityNameUses.get( useEntry.getKey() );
						final var value = currentUseKind == null
								? useEntry.getValue()
								: useEntry.getValue().stronger( currentUseKind );
						entityNameUses.put( useEntry.getKey(), value );
					}
				}
			}
		}
		return finalPredicate;
	}

	@Override
	public GroupedPredicate visitGroupedPredicate(SqmGroupedPredicate predicate) {
		return new GroupedPredicate( (Predicate) visitWithRequiredResult( predicate.getSubPredicate() ) );
	}

	/// Translate a junction while preserving the entity-name usages needed for table retention
	/// and treat/type restrictions.
	///
	/// Conjuncts share the current usage context because all of their restrictions apply together.
	///
	/// For a disjunction, collect each branch's usages independently, analyze them without
	/// modifying the snapshots, and then apply branch restrictions and propagate the usage
	/// summary. Table retention requires the union of entity usages, even when a branch has
	/// no usages. Restriction propagation additionally requires the corresponding restriction
	/// kind in every branch. Complete, identical usage maps allow restrictions to be factored
	/// out; otherwise each branch receives its own complete restriction.
	///
	/// Usages from the surrounding context are excluded from branch analysis and merged back
	/// after the disjunction's summary has been computed, so surrounding conjuncts retain
	/// their restrictions regardless of visitation order.
	@Override
	public Junction visitJunctionPredicate(SqmJunctionPredicate predicate) {
		final var subpredicates = predicate.getPredicates();
		if ( subpredicates.isEmpty() ) {
			final boolean conjunction = predicate.getOperator() == BooleanOperator.AND;
			final var junction = new Junction(
					conjunction ? Junction.Nature.CONJUNCTION : Junction.Nature.DISJUNCTION,
					getBooleanType()
			);
			junction.add( new BooleanExpressionPredicate( new QueryLiteral<>( conjunction, getBooleanType() ) ) );
			return junction;
		}

		// The AND path is simple - visit all child predicates and collect their
		// SQL AST forms into a SQL AST CONJUNCTION

		if ( predicate.getOperator() == BooleanOperator.AND ) {
			final List<Predicate> predicates = new ArrayList<>( subpredicates.size() );
			for ( var subpredicate : subpredicates ) {
				predicates.add( (Predicate) subpredicate.accept( this ) );
			}
			return new Junction( Junction.Nature.CONJUNCTION, predicates, getBooleanType() );
		}

		// The OR path builds a SQL AST DISJUNCTION.  It is more complicated because, unlike the AND
		// case, a restriction defined in one OR branch does not necessarily apply to the whole predicate.
		//
		// Consider (pseudo) -
		//		from Animal where (is Human AND shoeSize = 15) AND name = 'Steve'
		//
		// Here, the "is Human" restriction can safely be applied across the entire predicate.  The
		// restriction on `name` would still need to satisfy the restriction on being Human.
		//
		// Versus -
		//      from Animal where (is Human AND shoeSize = 15) OR name = 'Steve'
		//
		// Here, it cannot be safely applied across the entire predicate.  The restriction on `name`
		// needs to be evaluated independent of the restriction on being Human.

		final var disjunction = new Junction(
				Junction.Nature.DISJUNCTION,
				new ArrayList<>( subpredicates.size() ),
				getBooleanType()
		);
		final var parentUsages = captureEntityNameUses();
		boolean completed = false;
		try {
			// Collection: clearing only the outer map gives each branch independent inner maps.
			// Keep empty snapshots too: an unrestricted branch affects restriction propagation.
			final var branchUsages = new EntityNameUsageSnapshot[subpredicates.size()];
			for ( int i = 0; i < subpredicates.size(); i++ ) {
				tableGroupEntityNameUses.clear();
				disjunction.add( (Predicate) visitWithRequiredResult( subpredicates.get( i ) ) );
				branchUsages[i] = captureEntityNameUses();
			}

			// Analysis: preserve the snapshots for generating each branch's full restriction.
			final var analysis = analyzeDisjunctionEntityNameUses( branchUsages );
			// Application: attach restrictions before merging the summary and parent usages.
			// Restriction generation may register additional usages. Keep those in the outgoing context.
			tableGroupEntityNameUses.clear();
			if ( analysis != null ) {
				for ( int i = 0; i < branchUsages.length; i++ ) {
					final var branch = branchUsages[i];
					Predicate restriction = null;
					for ( int j = 0; j < branch.groups.length; j++ ) {
						final var group = branch.groups[j];
						final var groupAnalysis = analysis.get( group );
						if ( groupAnalysis.inScope && !groupAnalysis.canFactorRestrictions( branchUsages.length ) ) {
							restriction = combinePredicates(
									restriction,
									consumeConjunctTreatTypeRestriction( group, branch.usages[j] )
							);
						}
					}
					disjunction.getPredicates().set(
							i,
							combinePredicates( restriction, disjunction.getPredicates().get( i ) )
					);
				}
				analysis.forEach( (group, usages) -> {
					if ( !usages.propagatedUses.isEmpty() ) {
						mergeEntityNameUses( group, usages.propagatedUses );
					}
				} );
			}
			// Merge after branch-local downgrades, so restrictions from surrounding conjuncts survive.
			// Merge into the outgoing maps instead of mutating the captured parent maps.
			for ( int i = 0; i < parentUsages.groups.length; i++ ) {
				mergeEntityNameUses( parentUsages.groups[i], parentUsages.usages[i] );
			}
			completed = true;
			return disjunction;
		}
		finally {
			if ( !completed ) {
				// Restore usage bookkeeping if translation or restriction generation fails.
				tableGroupEntityNameUses.clear();
				for ( int i = 0; i < parentUsages.groups.length; i++ ) {
					tableGroupEntityNameUses.put( parentUsages.groups[i], parentUsages.usages[i] );
				}
			}
		}
	}

	/// Capture group and inner-map references without copying the entity-name maps.
	/// The caller clears the outer workspace before further translation; the captured inner
	/// maps must remain read-only through analysis and restriction generation.
	private EntityNameUsageSnapshot captureEntityNameUses() {
		if ( tableGroupEntityNameUses.isEmpty() ) {
			return EntityNameUsageSnapshot.EMPTY;
		}
		final var snapshot = new EntityNameUsageSnapshot( tableGroupEntityNameUses.size() );
		final int[] index = { 0 };
		tableGroupEntityNameUses.forEach( (group, usages) -> {
			snapshot.groups[index[0]] = group;
			snapshot.usages[index[0]++] = usages;
		} );
		return snapshot;
	}

	/// Build independent summaries keyed by table-group identity, leaving branch snapshots intact.
	/// Return null when no branch has usages, avoiding an analysis-map allocation in that case.
	private Map<TableGroup, DisjunctionEntityNameUses> analyzeDisjunctionEntityNameUses(
			EntityNameUsageSnapshot[] branches) {
		Map<TableGroup, DisjunctionEntityNameUses> analysis = null;
		for ( var branch : branches ) {
			if ( branch.groups.length != 0 && analysis == null ) {
				// One identity index per disjunction; distinct groups may describe the same entity.
				analysis = new IdentityHashMap<>( branch.groups.length );
			}
			for ( int i = 0; i < branch.groups.length; i++ ) {
				final var group = branch.groups[i];
				var groupAnalysis = analysis.get( group );
				if ( groupAnalysis == null ) {
					groupAnalysis = new DisjunctionEntityNameUses(
							getFromClauseAccess().findTableGroup( group.getNavigablePath() ) != null,
							group.getModelPart() instanceof EmbeddableValuedModelPart,
							branch.usages[i]
					);
					analysis.put( group, groupAnalysis );
				}
				groupAnalysis.addBranch( branch.usages[i] );
			}
		}
		if ( analysis != null ) {
			for ( var groupAnalysis : analysis.values() ) {
				groupAnalysis.finish( branches.length );
			}
		}
		return analysis;
	}

	/// Merge into the outgoing context, adopting the supplied map when no target exists.
	/// When a target exists, only that target is modified; captured source maps stay intact.
	private void mergeEntityNameUses(TableGroup group, Map<String, EntityNameUse> usages) {
		final var target = tableGroupEntityNameUses.putIfAbsent( group, usages );
		if ( target != null && target != usages ) {
			usages.forEach( (name, use) -> target.merge( name, use, BaseSqmToSqlAstConverter::strongerEntityNameUse ) );
		}
	}

	/// A required treat restriction must survive an optional use, irrespective of visitation order.
	private static EntityNameUse strongerEntityNameUse(EntityNameUse first, EntityNameUse second) {
		if ( first.getKind() == EntityNameUse.UseKind.TREAT && second.getKind() == EntityNameUse.UseKind.TREAT ) {
			if ( first == EntityNameUse.TREAT || second == EntityNameUse.TREAT ) {
				return EntityNameUse.TREAT;
			}
			if ( first == EntityNameUse.OPTIONAL_TREAT || second == EntityNameUse.OPTIONAL_TREAT ) {
				return EntityNameUse.OPTIONAL_TREAT;
			}
		}
		return first.stronger( second );
	}

	/// Compact snapshot with corresponding group and usage-map references at each array index.
	/// Inner maps are owned by the captured context and are not copied or mutated during analysis.
	private static final class EntityNameUsageSnapshot {
		private static final EntityNameUsageSnapshot EMPTY = new EntityNameUsageSnapshot( 0 );

		private final TableGroup[] groups;
		private final Map<String, EntityNameUse>[] usages;

		@SuppressWarnings("unchecked")
		private EntityNameUsageSnapshot(int size) {
			groups = new TableGroup[size];
			usages = new Map[size];
		}
	}

	/// Summary for one table group: the union retains required tables, while branch counts
	/// determine whether treat/filter usages may remain restrictions outside the disjunction.
	private static final class DisjunctionEntityNameUses {
		private final boolean inScope;
		private final boolean embeddable;
		private final Map<String, EntityNameUse> firstBranchUses;
		private final Map<String, EntityNameUse> propagatedUses;
		private boolean identicalBranchUses = true;
		private int branchCount;
		private int treatBranchCount;
		private int filterBranchCount;

		private DisjunctionEntityNameUses(
				boolean inScope,
				boolean embeddable,
				Map<String, EntityNameUse> firstBranchUses) {
			this.inScope = inScope;
			this.embeddable = embeddable;
			this.firstBranchUses = firstBranchUses;
			propagatedUses = new HashMap<>( firstBranchUses.size() );
		}

		private void addBranch(Map<String, EntityNameUse> uses) {
			branchCount++;
			identicalBranchUses &= firstBranchUses.equals( uses );
			if ( uses.containsValue( EntityNameUse.TREAT ) || uses.containsValue( EntityNameUse.OPTIONAL_TREAT ) ) {
				treatBranchCount++;
			}
			if ( uses.containsValue( EntityNameUse.FILTER ) ) {
				filterBranchCount++;
			}
			uses.forEach( (name, use) -> propagatedUses.merge( name, use, BaseSqmToSqlAstConverter::strongerEntityNameUse ) );
		}

		private void finish(int totalBranches) {
			if ( inScope ) {
				// Embeddable usages do not drive table pruning, and their restriction consumer
				// interprets every subtype name as a restriction, even for EXPRESSION usages.
				if ( embeddable && !canFactorRestrictions( totalBranches ) ) {
					propagatedUses.clear();
					return;
				}
				// A missing restriction kind in any branch prevents global restriction by that kind.
				// Retain the entity names as expressions so tables used by another branch are not pruned.
				propagatedUses.replaceAll( (name, use) -> switch ( use.getKind() ) {
					case TREAT -> treatBranchCount == totalBranches ? use : EntityNameUse.EXPRESSION;
					case FILTER -> filterBranchCount == totalBranches ? use : EntityNameUse.EXPRESSION;
					default -> use;
				} );
			}
		}

		/// Conservatively factor only identical complete maps present in every branch.
		/// A partial intersection of subtype names does not establish a common restriction:
		/// subtracting it could change the alternatives allowed by an individual branch.
		private boolean canFactorRestrictions(int totalBranches) {
			return branchCount == totalBranches && identicalBranchUses;
		}
	}

	@Override
	public Predicate visitMemberOfPredicate(SqmMemberOfPredicate predicate) {
		final var pluralPath = predicate.getPluralPath();
		prepareReusablePath( pluralPath, () -> null );

		final var pluralAttributeMapping =
				(PluralAttributeMapping)
						determineValueMapping( pluralPath );

		inferrableTypeAccessStack.push( () -> pluralAttributeMapping );

		final Expression lhs;
		try {
			lhs = (Expression) visitWithRequiredResult( predicate.getLeftHandExpression() );
		}
		finally {
			inferrableTypeAccessStack.pop();
		}

		final var parentFromClauseAccess = getFromClauseAccess();
		final var ownerTableGroup = parentFromClauseAccess.getTableGroup(
				pluralPath.getNavigablePath().getParent() );
		final var subQuerySpec = new QuerySpec( false );
		pushProcessingState(
				new SqlAstQueryPartProcessingStateImpl(
						subQuerySpec,
						getCurrentProcessingState(),
						this,
						currentClauseStack::getCurrent,
						false
				)
		);
		try {
			final var tableGroup = createCollectionSubQueryRoot( pluralAttributeMapping, ownerTableGroup,
					pluralPath.getNavigablePath(), subQuerySpec );

			final var elementDescriptor = pluralAttributeMapping.getElementDescriptor();
			if ( predicate.getLeftHandExpression() instanceof SqmParameter<?>
					&& elementDescriptor instanceof EntityAssociationMapping association
					&& !association.isReferenceToPrimaryKey() ) {
				// An entity parameter is compared by its identifier, which is not what the join table holds
				association.getAssociatedEntityMappingType().getIdentifierMapping().applySqlSelections(
						pluralPath.getNavigablePath().append( elementDescriptor.getPartName() ),
						( (PluralTableGroup) tableGroup ).getElementTableGroup(),
						this
				);
			}
			else {
				elementDescriptor.getInclusionCheckPart().applySqlSelections(
						pluralPath.getNavigablePath(),
						tableGroup,
						this
				);
			}
			final var subQuerySpecSelectClause = subQuerySpec.getSelectClause();
			subQuerySpec.applyPredicate(
					new ComparisonPredicate(
							toSingleExpression( subQuerySpecSelectClause.getSqlSelections(), lhs ),
							ComparisonOperator.EQUAL,
							lhs
					)
			);
			subQuerySpecSelectClause.getSqlSelections().clear();
			subQuerySpecSelectClause.addSqlSelection(
					new SqlSelectionImpl( new QueryLiteral<>( 1, basicType( Integer.class ) ) )
			);
		}
		finally {
			popProcessingStateStack();
		}

		return new ExistsPredicate(
				new SelectStatement( subQuerySpec ),
				predicate.isNegated(),
				getBooleanType()
		);
	}

	private Expression toSingleExpression(List<SqlSelection> sqlSelections, Expression inferenceSource) {
		assert !sqlSelections.isEmpty();

		if ( sqlSelections.size() == 1 ) {
			return sqlSelections.get( 0 ).getExpression();
		}
		else {
			final var expressions = new ArrayList<Expression>( sqlSelections.size() );
			for ( var sqlSelection : sqlSelections ) {
				expressions.add( sqlSelection.getExpression() );
			}
			return new SqlTuple( expressions,
					(MappingModelExpressible<?>)
							inferenceSource.getExpressionType() );
		}
	}

	@Override
	public NegatedPredicate visitNegatedPredicate(SqmNegatedPredicate predicate) {
		return new NegatedPredicate(
				(Predicate) visitWithRequiredResult( predicate.getWrappedPredicate() )
		);
	}

	@Override
	public Predicate visitComparisonPredicate(SqmComparisonPredicate predicate) {
		final var fromClauseIndex = fromClauseIndexStack.getCurrent();
		final var leftInstant = instantOfTemporalInTwoColumns(
				predicate.getLeftHandExpression(),
				predicate.getRightHandExpression()
		);
		final var rightInstant = instantOfTemporalInTwoColumns(
				predicate.getRightHandExpression(),
				predicate.getLeftHandExpression()
		);
		// a literal compared with the instant of such a date-time is a literal for that instant
		final var left = rightInstant != predicate.getRightHandExpression()
				? asLiteralOfInstant( leftInstant, rightInstant )
				: leftInstant;
		final var right = leftInstant != predicate.getLeftHandExpression()
				? asLiteralOfInstant( rightInstant, leftInstant )
				: rightInstant;
		final var operator = predicate.getEffectiveOperator();
		if ( ( left instanceof SqmEntityValuedSimplePath<?> && right instanceof SqmParameter<?> )
				|| ( right instanceof SqmEntityValuedSimplePath<?> && left instanceof SqmParameter<?> ) ) {
			final var association = foreignKeyForComparison( List.of( left, right ) );
			if ( association != null ) {
				return new ComparisonPredicate( comparisonKey( left, association ), operator,
						comparisonKey( right, association ), getBooleanType() );
			}
		}
		final Expression lhs;
		final Expression rhs;
		if ( ( left instanceof SqmParameter<?> || left instanceof SqmSubQuery<?> )
				&& right instanceof SqmPath<?> rightPath
				&& rightPath.getExpressible() instanceof EntityDomainType<?> ) {
			// Interpret the path first so its selected comparison key determines both the
			// rendered columns and entity-parameter extraction, or the selection of the subquery.
			rhs = interpretComparisonOperand( right, () -> determineRequiredMapping( left, fromClauseIndex ) );
			lhs = interpretComparisonOperand( left, () -> determineComparisonMapping( rhs, right, fromClauseIndex ) );
		}
		else {
			lhs = interpretComparisonOperand( left, () -> determineRequiredMapping( right, fromClauseIndex ) );
			rhs = interpretComparisonOperand( right, () -> determineComparisonMapping( right, lhs, left, fromClauseIndex ) );
		}

		// Avoid rendering predicate-valued expressions as scalar boolean comparisons.
		final Predicate booleanExpressionPredicate = toBooleanExpressionPredicate( lhs, operator, rhs );
		if ( booleanExpressionPredicate != null ) {
			return booleanExpressionPredicate;
		}
		else {
			handleTypeComparison( lhs, rhs, operator == ComparisonOperator.EQUAL );
			final Expression[] operands = asCurrentInstants( lhs, rhs );
			checkInstantsAreComparable( operands );
			return new ComparisonPredicate( operands[0], operator, operands[1], getBooleanType() );
		}
	}

	/// A date-time stored as its instant in one column and its offset or zone
	/// in a second is compared with a value occupying a single column, such
	/// as a literal, by its instant. Compared with a value which also has
	/// two parts, such as a parameter, it is left as it is.
	private SqmExpression<?> instantOfTemporalInTwoColumns(SqmExpression<?> operand, SqmExpression<?> other) {
		if ( SqmExpressionHelper.isCompositeTemporal( operand ) && !SqmExpressionHelper.isCompositeTemporal( other ) ) {
			final Integer length = operand.getTupleLength();
			final Integer otherLength = other.getTupleLength();
			if ( length != null && otherLength != null && length.intValue() != otherLength.intValue() ) {
				final var actual = SqmExpressionHelper.getActualExpression( operand );
				if ( operand.getJavaTypeDescriptor() != null
						&& operand.getJavaTypeDescriptor().getJavaTypeClass() == OffsetTime.class
						&& creationContext.getSessionFactory().getSessionFactoryOptions().isTemporalPreservationEnabled() ) {
					// its first column holds a time of day at UTC, in a column type which
					// differs by database and which need not compare as a time with an offset
					throw new SemanticException(
							"Cannot compare '" + ( (SqmPath<?>) operand ).getNavigablePath().getFullPath()
							+ "' with a value occupying a single column: with '"
							+ MappingSettings.TEMPORAL_PRESERVATION + "' enabled it is stored as its time at UTC"
							+ " and its offset in two columns; compare it with a parameter instead"
					);
				}
				return actual;
			}
		}
		return operand;
	}

	/// With temporal preservation enabled, a literal for an `Instant`,
	/// `OffsetDateTime` or `ZonedDateTime` which is compared with the instant
	/// of a date-time stored in two columns is replaced by a literal for its
	/// instant, of the type of the column which holds that instant, so that it
	/// is rendered the way that column needs. Anything else is left as it is.
	private SqmExpression<?> asLiteralOfInstant(SqmExpression<?> operand, SqmExpression<?> instantPath) {
		if ( operand instanceof SqmLiteral<?> literal
				&& instantPath.getJavaTypeDescriptor() != null
				&& instantPath.getJavaTypeDescriptor().getJavaTypeClass() == Instant.class
				&& instantPath.getExpressible() != null
				&& creationContext.getSessionFactory().getSessionFactoryOptions().isTemporalPreservationEnabled() ) {
			final Instant instant = TemporalPreservationGuard
					.instantOf( literal.getLiteralValue() );
			if ( instant != null ) {
				//noinspection unchecked
				return new SqmLiteral<>(
						instant,
						(SqmBindableType<Instant>) instantPath.getExpressible(),
						literal.nodeBuilder()
				);
			}
		}
		return operand;
	}

	/// As [#instantOfTemporalInTwoColumns(SqmExpression, SqmExpression)], for
	/// the operands of a predicate which has more than two, such as `between`
	/// and `in`. Where any of them occupies a single column, every date-time
	/// stored in two columns stands for its instant.
	private List<SqmExpression<?>> instantsOfTemporalsInTwoColumns(List<? extends SqmExpression<?>> operands) {
		SqmExpression<?> single = null;
		boolean anyInTwoColumns = false;
		for ( var operand : operands ) {
			if ( SqmExpressionHelper.isCompositeTemporal( operand ) ) {
				anyInTwoColumns = true;
			}
			else if ( single == null && Integer.valueOf( 1 ).equals( operand.getTupleLength() ) ) {
				single = operand;
			}
		}
		if ( !anyInTwoColumns || single == null ) {
			return new ArrayList<>( operands );
		}
		final List<SqmExpression<?>> result = new ArrayList<>( operands.size() );
		for ( var operand : operands ) {
			if ( operand instanceof SqmParameter<?> ) {
				// A parameter compared with a date-time stored in two columns stands
				// for both of them, and cannot stand for the instant alone.
				throw new SemanticException(
						"Cannot compare a date-time stored in two columns with parameters and with values"
						+ " occupying a single column, such as literals, in the same predicate;"
						+ " use parameters for all of them, or for none"
				);
			}
			result.add( instantOfTemporalInTwoColumns( operand, single ) );
		}
		// a literal compared with the instant of such a date-time is a literal for that instant
		for ( int i = 0; i < result.size(); i++ ) {
			if ( result.get( i ) != operands.get( i ) ) {
				final var instantPath = result.get( i );
				result.replaceAll( operand -> asLiteralOfInstant( operand, instantPath ) );
				break;
			}
		}
		return result;
	}

	/// A parameter may be compared by the referenced key if every association in the
	/// predicate exposes that same key and its target does not need to be joined.
	private @Nullable ToOneAttributeMapping foreignKeyForComparison(
			List<? extends SqmExpression<?>> operands) {
		ToOneAttributeMapping association = null;
		boolean hasParameter = false;
		for ( var operand : operands ) {
			if ( operand instanceof SqmParameter<?> ) {
				hasParameter = true;
			}
			else if ( operand instanceof SqmEntityValuedSimplePath<?> path ) {
				final var toOne = comparisonAssociation( path );
				if ( toOne == null ) {
					return null;
				}
				if ( association != null && association.getForeignKeyDescriptor().getTargetPart()
						!= toOne.getForeignKeyDescriptor().getTargetPart() ) {
					return null;
				}
				association = toOne;
			}
			else if ( !( operand instanceof SqmLiteral<?> ) ) {
				return null;
			}
		}
		return hasParameter ? association : null;
	}

	private @Nullable ToOneAttributeMapping comparisonAssociation(SqmEntityValuedSimplePath<?> path) {
		final var mapping = resolveMappingModelExpressible( path, getMappingMetamodel(),
				getFromClauseIndex()::findTableGroup );
		return mapping instanceof ToOneAttributeMapping toOne && !toOne.isReferenceToPrimaryKey()
				&& canUseForeignKey( toOne, this ) ? toOne : null;
	}

	private Expression comparisonKey(SqmExpression<?> operand, ToOneAttributeMapping association) {
		if ( operand instanceof SqmParameter<?> ) {
			final var parameter = getSqmParameter( operand );
			final var queryParameter = parameterMapping.getQueryParameter( parameter );
			final var binding = domainParameterBindings.getBinding( queryParameter );
			if ( parameterMapping.lookupAssociationKeys() ) {
				// the translation is independent of the binding
				return parameterKey( parameter, association, false );
			}
			final var targetKey = association.getForeignKeyDescriptor().getTargetPart();
			final boolean available = AssociationKeyAccess.isAvailable( binding.getBindValue(), targetKey );
			parameterMapping.registerAssociationKeyAccess( new AssociationKeyAccess( queryParameter, targetKey, available ) );
			return parameterKey( parameter, association, available );
		}
		return interpretComparisonOperand( operand, () -> association );
	}

	private Expression parameterKey(SqmParameter<?> parameter, ToOneAttributeMapping association, boolean available) {
		if ( available ) {
			return consumeSqmParameter( parameter, association, (i, p) -> {} );
		}
		final var identifier = consumeSqmParameter( parameter, association.getAssociatedEntityMappingType(), (i, p) -> {} );
		return lookupKeyByIdentifier( association, identifier );
	}

	private Expression lookupKeyByIdentifier(ToOneAttributeMapping association, Expression identifier) {
		final var entity = association.getAssociatedEntityMappingType();
		final var restrictions = new PredicateCollector();
		final var target = entity.createRootTableGroup( true, new NavigablePath( entity.getEntityName() ),
				null, null, () -> restrictions, this );
		final var id = buildColumnReferenceExpression( target, entity.getIdentifierMapping(),
				getSqlExpressionResolver(), getCreationContext().getSessionFactory() );
		restrictions.accept( new ComparisonPredicate( id, ComparisonOperator.EQUAL, identifier, getBooleanType() ) );
		return selectKey( association.getForeignKeyDescriptor().getTargetPart(), target, restrictions.getPredicate() );
	}

	private Expression interpretComparisonOperand(
			SqmExpression<?> operand,
			Supplier<MappingModelExpressible<?>> inferredMapping) {
		inferrableTypeAccessStack.push( inferredMapping );
		try {
			return (Expression) visitWithRequiredResult( operand );
		}
		finally {
			inferrableTypeAccessStack.pop();
		}
	}

	/// The mapping from which an operand compared with the given operand is inferred.
	/// An entity-valued path is rendered as a primary key or as a foreign key, and the
	/// other operand must be rendered with the same key, or bound to it if it is a parameter.
	private MappingModelExpressible<?> determineComparisonMapping(
			Expression interpretation,
			SqmExpression<?> operand,
			FromClauseIndex fromClauseIndex) {
		return interpretation instanceof EntityValuedPathInterpretation<?> entityPath
				? entityPath.getParameterInferenceMapping()
				: determineValueMapping( operand, fromClauseIndex );
	}

	/// The mapping from which the given operand is inferred, when it is compared with
	/// an operand which was already interpreted. A parameter, and an entity which may be
	/// compared by any of its keys, takes the key with which the other operand was rendered.
	/// Two associations are each rendered according to the mapping of the other.
	private MappingModelExpressible<?> determineComparisonMapping(
			SqmExpression<?> operand,
			Expression otherInterpretation,
			SqmExpression<?> other,
			FromClauseIndex fromClauseIndex) {
		return operand instanceof SqmParameter<?>
			|| isComparedByAnyKey( operand, fromClauseIndex )
			|| isComparedByAnyKey( other, fromClauseIndex )
				? determineComparisonMapping( otherInterpretation, other, fromClauseIndex )
				: determineValueMapping( other, fromClauseIndex );
	}

	/// The mapping which the given operand of a comparison requires of the other operand,
	/// if that operand is interpreted first, or `null` if it requires none. When a common
	/// foreign key is available, [#comparisonKey] handles entity parameters. Otherwise,
	/// a parameter with an identifier requires that identifier. A root, subquery selection,
	/// or entity literal may be compared by any of its keys.
	private MappingModelExpressible<?> determineRequiredMapping(SqmExpression<?> operand, FromClauseIndex fromClauseIndex) {
		return isComparedByAnyKey( operand, fromClauseIndex ) ? null : determineValueMapping( operand, fromClauseIndex );
	}

	/// The mapping which the given operands of a comparison require of the other operand:
	/// that of the first operand to require one. Without a common foreign key, an entity
	/// parameter requiring the identifier takes precedence.
	private MappingModelExpressible<?> determineRequiredMapping(
			List<? extends SqmExpression<?>> operands,
			FromClauseIndex fromClauseIndex) {
		MappingModelExpressible<?> required = null;
		MappingModelExpressible<?> identifier = null;
		for ( var operand : operands ) {
			final var mapping = determineValueMapping( operand, fromClauseIndex );
			if ( mapping != null ) {
				if ( !( mapping instanceof EntityValuedModelPart || mapping instanceof PluralAttributeMapping ) ) {
					// not a comparison of entities
					return required == null ? mapping : required;
				}
				else if ( isComparedByAnyKey( operand, fromClauseIndex ) ) {
					continue;
				}
				else if ( operand instanceof SqmParameter<?> ) {
					identifier = mapping;
				}
				else if ( required == null ) {
					required = mapping;
				}
			}
		}
		return identifier == null ? required : identifier;
	}

	private boolean isComparedByAnyKey(SqmExpression<?> operand, FromClauseIndex fromClauseIndex) {
		if ( operand instanceof SqmParameter<?> parameter && parameter.isEntityWithoutIdentifier() ) {
			return true;
		}
		// a join of an association which cannot be compared by its foreign key has the mapping of its entity too
		return ( operand instanceof SqmFrom<?, ?> && !( operand instanceof SqmAttributeJoin<?, ?> )
					|| operand instanceof SqmSubQuery<?>
					|| operand instanceof SqmAny<?>
					|| operand instanceof SqmEvery<?>
					// the value of a literal is at hand, along with every key of the entity
					|| operand instanceof SqmLiteral<?> )
			&& determineValueMapping( operand, fromClauseIndex ) instanceof EntityMappingType;
	}

	private Predicate toBooleanExpressionPredicate(Expression lhs, ComparisonOperator operator, Expression rhs) {
		final Boolean rhsLiteral = booleanLiteralValue( rhs );
		if ( lhs instanceof Predicate predicate && rhsLiteral != null ) {
			return toBooleanExpressionPredicate( predicate, operator, rhsLiteral );
		}

		final Boolean lhsLiteral = booleanLiteralValue( lhs );
		if ( lhsLiteral != null && rhs instanceof Predicate predicate ) {
			return toBooleanExpressionPredicate( predicate, operator, lhsLiteral );
		}

		return null;
	}

	private static Boolean booleanLiteralValue(Expression expression) {
		// UnparsedNumericLiteral.getLiteralValue() parses
		// and may fail when the inferred type is too narrow
		if ( expression instanceof QueryLiteral<?> literal
				&& literal.getLiteralValue() instanceof Boolean booleanLiteral ) {
			return booleanLiteral;
		}
		else if ( expression instanceof JdbcLiteral<?> literal
				&& literal.getLiteralValue() instanceof Boolean booleanLiteral ) {
			return booleanLiteral;
		}
		return null;
	}

	private Predicate toBooleanExpressionPredicate(Predicate predicate, ComparisonOperator operator, boolean literal) {
		return switch ( operator ) {
			case EQUAL -> literal ? predicate : negateBooleanExpressionPredicate( predicate );
			case NOT_EQUAL -> literal ? negateBooleanExpressionPredicate( predicate ) : predicate;
			default -> null;
		};
	}

	private Predicate negateBooleanExpressionPredicate(Predicate predicate) {
		if ( predicate instanceof BooleanExpressionPredicate booleanExpressionPredicate ) {
			return new BooleanExpressionPredicate(
					booleanExpressionPredicate.getExpression(),
					!booleanExpressionPredicate.isNegated(),
					booleanExpressionPredicate.getExpressionType()
			);
		}
		else if ( predicate instanceof NegatedPredicate negatedPredicate ) {
			return negatedPredicate.getPredicate();
		}
		else {
			return new NegatedPredicate( predicate );
		}
	}

	private void handleTypeComparison(Expression lhs, Expression rhs, boolean inclusive) {
		final DiscriminatorPathInterpretation<?> typeExpression;
		final EntityTypeLiteral literalExpression;
		if ( lhs instanceof DiscriminatorPathInterpretation ) {
			typeExpression = (DiscriminatorPathInterpretation<?>) lhs;
			literalExpression = rhs instanceof EntityTypeLiteral ? (EntityTypeLiteral) rhs : null;
		}
		else if ( rhs instanceof DiscriminatorPathInterpretation ) {
			typeExpression = (DiscriminatorPathInterpretation<?>) rhs;
			literalExpression = lhs instanceof EntityTypeLiteral ? (EntityTypeLiteral) lhs : null;
		}
		else {
			return;
		}
		handleTypeComparison(
				typeExpression,
				literalExpression != null ? singletonList( literalExpression ) : null,
				inclusive
		);
	}

	private void handleTypeComparison(
			DiscriminatorPathInterpretation<?> typeExpression,
			List<EntityTypeLiteral> literalExpressions,
			boolean inclusive) {
		final var tableGroup =
				getFromClauseIndex()
						.getTableGroup( typeExpression.getNavigablePath().getParent() );
		if ( tableGroup.getModelPart().getPartMappingType() instanceof EntityMappingType entityMappingType ) {
			if ( entityMappingType.getDiscriminatorMapping().hasPhysicalColumn() ) {
				// If the entity has a physical discriminator column we don't need to register any FILTER usages.
				// Register only an EXPRESSION usage to prevent pruning of the root type's table reference which
				// contains the physical discriminator column
				registerEntityNameUsage( tableGroup, EntityNameUse.EXPRESSION,
						entityMappingType.getRootEntityDescriptor().getEntityName() );
			}
			else {
				final var subMappingTypes = entityMappingType.getSubMappingTypes();
				if ( literalExpressions == null ) {
					// We have to assume all types are possible and can't do optimizations
					registerEntityNameUsage( tableGroup, EntityNameUse.FILTER,
							entityMappingType.getEntityName() );
					for ( var subMappingType : subMappingTypes ) {
						registerEntityNameUsage( tableGroup, EntityNameUse.FILTER,
								subMappingType.getEntityName() );
					}
				}
				else {
					if ( inclusive ) {
						for ( var literalExpr : literalExpressions ) {
							registerEntityNameUsage( tableGroup, EntityNameUse.FILTER,
									literalExpr.getEntityTypeDescriptor().getEntityName() );
						}
					}
					else {
						final Set<String> excludedEntityNames =
								new HashSet<>( subMappingTypes.size() );
						for ( var literalExpr : literalExpressions ) {
							excludedEntityNames.add( literalExpr.getEntityTypeDescriptor().getEntityName() );
						}
						if ( !excludedEntityNames.contains( entityMappingType.getEntityName() ) ) {
							registerEntityNameUsage( tableGroup, EntityNameUse.FILTER,
									entityMappingType.getEntityName() );
						}
						for ( var subMappingType : subMappingTypes ) {
							if ( !excludedEntityNames.contains( subMappingType.getEntityName() ) ) {
								registerEntityNameUsage( tableGroup, EntityNameUse.FILTER,
										subMappingType.getEntityName() );
							}
						}
					}
				}
			}
		}
	}

	@Override
	public Object visitIsEmptyPredicate(SqmEmptinessPredicate predicate) {
		prepareReusablePath( predicate.getPluralPath(), () -> null );

		final var subQuerySpec = new QuerySpec( false, 1 );

		final var parentFromClauseAccess = getFromClauseAccess();
		final var subQueryState = new SqlAstQueryPartProcessingStateImpl(
				subQuerySpec,
				getCurrentProcessingState(),
				this,
				currentClauseStack::getCurrent,
				true
		);

		pushProcessingState( subQueryState );
		try {
			final var sqmPluralPath = predicate.getPluralPath();

			final var pluralPathNavPath = sqmPluralPath.getNavigablePath();
			final var parentNavPath = pluralPathNavPath.getParent();
			assert parentNavPath != null;

			final var parentTableGroup = parentFromClauseAccess.getTableGroup( parentNavPath );
			final var tableGroup = new CorrelatedTableGroup(
					parentTableGroup,
					sqlAliasBaseManager.createSqlAliasBase( parentTableGroup.getGroupAlias() ),
					subQuerySpec,
					subQuerySpec::applyPredicate,
					getSessionFactory()
			);
			subQueryState.getSqlAstCreationState().getFromClauseAccess()
					.registerTableGroup( parentNavPath, tableGroup );
			registerPluralTableGroupParts( tableGroup );

			final var pluralAttributeMapping =
					(PluralAttributeMapping)
							visitPluralValuedPath( sqmPluralPath )
									.getExpressionType();
			// The creation of the table group join against the correlated table group
			// has the side effect that the from and where clause of the sub-query are set
			tableGroup.addTableGroupJoin(
					pluralAttributeMapping.createTableGroupJoin(
							pluralPathNavPath,
							tableGroup,
							sqmPluralPath.getExplicitAlias(),
							null,
							SqlAstJoinType.INNER,
							false,
							false,
							this
					)
			);

			final var collectionKeyDescriptor = pluralAttributeMapping.getKeyDescriptor();
			final int jdbcTypeCount = collectionKeyDescriptor.getJdbcTypeCount();
			assert jdbcTypeCount > 0;

			final var jdbcLiteral = new JdbcLiteral<>( 1, basicType( Integer.class ) );
			subQuerySpec.getSelectClause().addSqlSelection( new SqlSelectionImpl( jdbcLiteral ) );

			return new ExistsPredicate( subQuerySpec, !predicate.isNegated(), getBooleanType() );
		}
		finally {
			popProcessingStateStack();
		}
	}

	@Override
	public BetweenPredicate visitBetweenPredicate(SqmBetweenPredicate predicate) {
		// a date-time stored in two columns is compared with bounds occupying a single column by its instant
		final var operands = instantsOfTemporalsInTwoColumns( List.of(
				predicate.getExpression(),
				predicate.getLowerBound(),
				predicate.getUpperBound()
		) );
		final SqmExpression<?> sqmExpression = operands.get( 0 );
		final SqmExpression<?> sqmLowerBound = operands.get( 1 );
		final SqmExpression<?> sqmUpperBound = operands.get( 2 );
		final var association = foreignKeyForComparison( operands );
		if ( association != null ) {
			return new BetweenPredicate( comparisonKey( sqmExpression, association ),
					comparisonKey( sqmLowerBound, association ),
					comparisonKey( sqmUpperBound, association ),
					predicate.isNegated(), getBooleanType() );
		}
		final var fromClauseIndex = fromClauseIndexStack.getCurrent();
		final var parameterMapping = operands.stream().anyMatch( SqmParameter.class::isInstance )
				? determineRequiredMapping( operands, fromClauseIndex )
				: null;
		final var entityParameterMapping = parameterMapping instanceof EntityMappingType ? parameterMapping : null;
		final Expression expression;
		final Expression lowerBound;
		final Expression upperBound;

		inferrableTypeAccessStack.push(
				() -> entityParameterMapping != null ? entityParameterMapping
						: determineRequiredMapping( List.of( sqmLowerBound, sqmUpperBound ), fromClauseIndex )
		);

		try {
			expression = (Expression) visitWithRequiredResult( sqmExpression );
		}
		finally {
			inferrableTypeAccessStack.pop();
		}

		inferrableTypeAccessStack.push(
				() -> entityParameterMapping != null ? entityParameterMapping : coalesceSuppliedValues(
						() -> determineComparisonMapping( sqmLowerBound, expression, sqmExpression, fromClauseIndex ),
						() -> determineValueMapping( sqmUpperBound, fromClauseIndex )
				)
		);
		try {
			lowerBound = (Expression) visitWithRequiredResult( sqmLowerBound );
		}
		finally {
			inferrableTypeAccessStack.pop();
		}

		inferrableTypeAccessStack.push(
				() -> entityParameterMapping != null ? entityParameterMapping : coalesceSuppliedValues(
						() -> determineComparisonMapping( sqmUpperBound, expression, sqmExpression, fromClauseIndex ),
						() -> determineValueMapping( sqmLowerBound, fromClauseIndex )
				)
		);
		try {
			upperBound = (Expression) visitWithRequiredResult( sqmUpperBound );
		}
		finally {
			inferrableTypeAccessStack.pop();
		}

		final Expression[] compared = asCurrentInstants( expression, lowerBound, upperBound );
		checkInstantsAreComparable( compared );
		return new BetweenPredicate(
				compared[0],
				compared[1],
				compared[2],
				predicate.isNegated(),
				getBooleanType()
		);
	}

	@Override
	public LikePredicate visitLikePredicate(SqmLikePredicate predicate) {
		final var matchExpression = predicate.getMatchExpression();
		final var pattern = predicate.getPattern();
		return new LikePredicate(
				visitWithInferredType( matchExpression, pattern ),
				visitWithInferredType( pattern, matchExpression ),
				predicate.getEscapeCharacter() == null ?
						null :
						(Expression)
								visitWithInferredType( predicate.getEscapeCharacter(),
										() -> basicType( Character.class ) ),
				predicate.isNegated(),
				predicate.isCaseSensitive(),
				getBooleanType()
		);
	}

	@Override
	public NullnessPredicate visitIsNullPredicate(SqmNullnessPredicate predicate) {
		final Expression expression;
		if ( predicate.getExpression() instanceof SqmEntityValuedSimplePath<?> entityValuedPath ) {
			inferrableTypeAccessStack.push( () -> basicType( Object.class ) );
			expression = withTreatRestriction( prepareReusablePath(
					entityValuedPath,
					fromClauseIndexStack.getCurrent(),
					() -> EntityValuedPathInterpretation.from(
							entityValuedPath,
							getInferredValueMapping(),
							this
					),
					true
			), entityValuedPath );
			inferrableTypeAccessStack.pop();
		}
		else {
			expression = nullnessOperand( predicate.getExpression() );
		}
		return new NullnessPredicate( expression, predicate.isNegated(), getBooleanType() );
	}

	private Expression nullnessOperand(SqmExpression<?> operand) {
		if ( operand instanceof SqmParameter<?> parameter
				&& parameter.getAnticipatedType() instanceof SqmBasicValuedSimplePath<?> path ) {
			final var mapping = resolveMappingModelExpressible( path, domainModel, getFromClauseIndex()::findTableGroup );
			if ( hasOpaqueComparison( mapping ) ) {
				return nullnessIndicator( parameter );
			}
		}
		return (Expression) visitWithInferredType( operand, () -> basicType( Object.class ) );
	}

	private Expression nullnessIndicator(SqmParameter<?> parameter) {
		// A null check contributes no type information. Preserve the mapping
		// of a plain column compared with this parameter earlier in the query.
		final var expression = (Expression) visitWithInferredType(
				parameter,
				() -> sqmParameterMappingModelTypes.get( parameter )
		);
		if ( !( expression instanceof SqmParameterInterpretation interpretation )
				|| !( interpretation.getResolvedExpression() instanceof JdbcParameter source ) ) {
			return expression;
		}
		// A bare "? is null" might not accept the stored binary value.
		// Bind only a null indicator to avoid sending the plaintext.
		final var integer = basicType( Integer.class );
		return JdbcParameterFactory.custom(
				integer,
				(statement, position, bindings, context) -> {
					final Integer indicator = bindings.getBinding( source ).getBindValue() == null ? null : 1;
					integer.getJdbcValueBinder().bind( statement, indicator, position, context.getSession() );
				}
		);
	}

	@Override
	public Object visitIsTruePredicate(SqmTruthnessPredicate predicate) {
		return new ThruthnessPredicate(
				(Expression)
						visitWithInferredType( predicate.getExpression(),
								() -> basicType( Boolean.class ) ),
				predicate.getBooleanValue(),
				predicate.isNegated(),
				getBooleanType()
		);
	}

	private @Nullable ToOneAttributeMapping foreignKeyForInList(SqmInListPredicate<?> predicate) {
		final var test = predicate.getTestExpression();
		final var elements = predicate.getListExpressions();
		if ( test instanceof SqmEntityValuedSimplePath<?> path ) {
			return elements.stream().anyMatch( SqmParameter.class::isInstance ) ? comparisonAssociation( path ) : null;
		}
		if ( !( test instanceof SqmParameter<?> || test instanceof SqmLiteral<?> ) ) {
			return null;
		}
		final List<SqmExpression<?>> operands = new ArrayList<>( elements.size() + 1 );
		operands.add( test );
		for ( var element : elements ) {
			if ( !( element instanceof SqmSubQuery<?> ) ) {
				operands.add( element );
			}
		}
		return foreignKeyForComparison( operands );
	}

	private Expression inListComparisonKey(SqmExpression<?> element, ToOneAttributeMapping association) {
		if ( element instanceof SqmParameter<?> || element instanceof SqmLiteral<?> ) {
			return comparisonKey( element, association );
		}
		final var entity = association.getAssociatedEntityMappingType();
		// The first selection alone does not determine the key for every branch of a set operation.
		final var required = element instanceof SqmSubQuery<?> subQuery && !subQuery.getQueryPart().isSimpleQueryPart()
				? entity : determineRequiredMapping( element, getFromClauseIndex() );
		if ( required == null
				|| required instanceof ToOneAttributeMapping toOne
						&& canUseForeignKey( toOne, this )
						&& toOne.getForeignKeyDescriptor().getTargetPart() == association.getForeignKeyDescriptor().getTargetPart() ) {
			return comparisonKey( element, association );
		}
		// The element exposes a different key. Resolve the referenced key on that side
		// of the comparison so the owner can still be searched by its foreign key.
		return lookupKeyByIdentifier( association, interpretComparisonOperand( element, () -> entity ) );
	}

	@Override
	public Predicate visitInListPredicate(SqmInListPredicate<?> predicate) {
		final var listExpressions = predicate.getListExpressions();
		final var association = foreignKeyForInList( predicate );
		if ( listExpressions.size() == 1 && listExpressions.get( 0 ) instanceof SqmParameter<?> single
				&& single.allowMultiValuedBinding() ) {
			final var parameter = getSqmParameter( single );
			final var queryParameter = parameterMapping.getQueryParameter( parameter );
			final var binding = domainParameterBindings.getBinding( queryParameter );
			if ( binding.isMultiValued() ) {
				return finishInListPredicate(
						processInSingleParameter( predicate, parameter, queryParameter, binding, association ),
						association != null );
			}
		}

		if ( association != null ) {
			final var inList = new InListPredicate( comparisonKey( predicate.getTestExpression(), association ),
					predicate.isNegated(), getBooleanType() );
			for ( var expression : listExpressions ) {
				inList.addExpression( inListComparisonKey( expression, association ) );
			}
			return finishInListPredicate( inList, true );
		}

		// otherwise - no special case...
		final var fromClauseIndex = fromClauseIndexStack.getCurrent();
		// a date-time stored in two columns is compared with values occupying a single column by its instant
		final List<SqmExpression<?>> inOperands = new ArrayList<>( listExpressions.size() + 1 );
		inOperands.add( predicate.getTestExpression() );
		inOperands.addAll( listExpressions );
		final var operands = instantsOfTemporalsInTwoColumns( inOperands );
		final SqmExpression<?> sqmTestExpression = operands.get( 0 );
		final List<SqmExpression<?>> sqmListExpressions = operands.subList( 1, operands.size() );
		inferrableTypeAccessStack.push( () -> {
			if ( sqmTestExpression instanceof SqmParameter<?> parameter
					&& !isComparedByAnyKey( parameter, fromClauseIndex ) ) {
				final var mapping = determineValueMapping( sqmTestExpression, fromClauseIndex );
				if ( mapping instanceof EntityMappingType ) {
					return mapping;
				}
			}
			return determineRequiredMapping( sqmListExpressions, fromClauseIndex );
		} );
		final Expression testExpression;
		try {
			testExpression = (Expression) visitWithRequiredResult( sqmTestExpression );
		}
		finally {
			inferrableTypeAccessStack.pop();
		}

		final var inPredicate = new InListPredicate( testExpression, predicate.isNegated(), getBooleanType() );

		inferrableTypeAccessStack.push(
				() -> determineComparisonMapping( testExpression, sqmTestExpression, fromClauseIndex ) );

		try {
			for ( var expression : sqmListExpressions ) {
				inPredicate.addExpression( (Expression) visitWithRequiredResult( expression ) );
			}
		}
		finally {
			inferrableTypeAccessStack.pop();
		}
		return finishInListPredicate( inPredicate, false );
	}

	private Predicate finishInListPredicate(InListPredicate inPredicate, boolean comparingForeignKeys) {
		handleTypeComparison( inPredicate );
		final List<Expression> compared = new ArrayList<>( inPredicate.getListExpressions() );
		compared.add( inPredicate.getTestExpression() );
		checkInstantsAreComparable( compared.toArray( new Expression[0] ) );
		final var elements = inPredicate.getListExpressions();
		// A leading scalar subquery may parse as IN (subquery), changing null semantics.
		// Lists with a lookup among ordinary parameters also cannot use the dialect's
		// usual splitting and padding for lists of JDBC parameters.
		if ( comparingForeignKeys ? elements.stream().anyMatch( BaseSqmToSqlAstConverter::isKeySubquery )
				: !elements.isEmpty() && elements.get( 0 ) instanceof EntityValuedPathInterpretation<?> path
						&& isKeySubquery( path.getSqlExpression() ) ) {
			final var operator = inPredicate.isNegated() ? ComparisonOperator.NOT_EQUAL : ComparisonOperator.EQUAL;
			final var junction = new Junction( inPredicate.isNegated() ? Junction.Nature.CONJUNCTION : Junction.Nature.DISJUNCTION,
					getBooleanType() );
			for ( var element : elements ) {
				junction.add( new ComparisonPredicate( inPredicate.getTestExpression(), operator, element, getBooleanType() ) );
			}
			return junction;
		}
		return inPredicate;
	}

	private static boolean isKeySubquery(Expression expression) {
		return ( expression instanceof SqlTuple tuple ? tuple.getExpressions().get( 0 ) : expression ) instanceof SelectStatement;
	}

	/// The operands in which [#asCurrentInstants] replaced `current_timestamp`
	/// or `local datetime` by the current instant. Such an operand denotes an
	/// instant, although its type may still be that of a date and time
	/// without a time zone.
	private final Set<Expression> currentInstants = Collections.newSetFromMap( new IdentityHashMap<>() );

	/// With temporal preservation enabled, `current_timestamp` and
	/// `local datetime` compared with an instant stand for the current
	/// instant, in the form which the column holding that instant needs.
	/// What the database itself returns for them is in the time zone of its
	/// session, or of the server, and would be compared with the stored
	/// value as if it were at UTC wherever the column holds the date and
	/// time at UTC.
	private Expression[] asCurrentInstants(Expression... operands) {
		if ( !creationContext.getSessionFactory().getSessionFactoryOptions().isTemporalPreservationEnabled() ) {
			return operands;
		}
		JdbcMapping instant = null;
		for ( var operand : operands ) {
			final var jdbcMapping = singleJdbcMapping( operand );
			if ( jdbcMapping != null && instantBasis( jdbcMapping ) != null ) {
				instant = jdbcMapping;
				break;
			}
		}
		if ( instant != null ) {
			for ( int i = 0; i < operands.length; i++ ) {
				final var replaced = asCurrentInstant( operands[i], instant );
				if ( replaced != operands[i] ) {
					// what is computed from the current instant keeps the type it had
					currentInstants.add( replaced );
					operands[i] = replaced;
				}
			}
		}
		return operands;
	}

	/// Replace `current_timestamp` and `local datetime`, also as what a date
	/// and time is computed from, by the current instant.
	@SuppressWarnings({"rawtypes", "unchecked"})
	private Expression asCurrentInstant(Expression expression, JdbcMapping instant) {
		if ( expression instanceof SelfRenderingFunctionSqlAstExpression<?> function ) {
			if ( isFunctionRegisteredAs( function, "current_timestamp", "local_datetime" ) ) {
				return new SelfRenderingSqlFragmentExpression(
						TemporalPreservationGuard.currentInstantExpression(
								getDialect(),
								instant,
								true,
								"the result of the function '" + function.getFunctionName() + "'"
						),
						instant
				);
			}
			// not an aggregate or a window function, which have more than their arguments
			if ( function.getClass() == SelfRenderingFunctionSqlAstExpression.class ) {
				final var arguments = function.getArguments();
				final List<SqlAstNode> replaced = new ArrayList<>( arguments.size() );
				boolean changed = false;
				for ( var argument : arguments ) {
					if ( argument instanceof Expression argumentExpression ) {
						final var replacement = asCurrentInstant( argumentExpression, instant );
						changed = changed || replacement != argumentExpression;
						replaced.add( replacement );
					}
					else {
						replaced.add( argument );
					}
				}
				if ( changed ) {
					return new SelfRenderingFunctionSqlAstExpression(
							function.getFunctionName(),
							function.getFunctionRenderer(),
							replaced,
							function.getType(),
							function.getExpressible()
					);
				}
			}
		}
		else if ( expression instanceof BinaryArithmeticExpression arithmetic ) {
			final var left = asCurrentInstant( arithmetic.getLeftHandOperand(), instant );
			final var right = asCurrentInstant( arithmetic.getRightHandOperand(), instant );
			if ( left != arithmetic.getLeftHandOperand() || right != arithmetic.getRightHandOperand() ) {
				return new BinaryArithmeticExpression( left, arithmetic.getOperator(), right, arithmetic.getExpressionType() );
			}
		}
		return expression;
	}

	private static @Nullable JdbcMapping singleJdbcMapping(Expression operand) {
		// only a single value; a tuple type cannot even say how many it has
		final var type = operand.getExpressionType();
		if ( type instanceof JdbcMapping mapping ) {
			return mapping;
		}
		else if ( type instanceof BasicValuedMapping basicValued ) {
			return basicValued.getJdbcMapping();
		}
		else {
			return null;
		}
	}

	/// How the instant of an `Instant`, `OffsetDateTime` or `ZonedDateTime`
	/// is held, or `null` for anything else.
	private @Nullable TemporalPreservation.InstantBasis instantBasis(JdbcMapping jdbcMapping) {
		final var javaClass = jdbcMapping.getJdbcJavaType().getJavaTypeClass();
		if ( javaClass != Instant.class && javaClass != OffsetDateTime.class && javaClass != ZonedDateTime.class ) {
			return null;
		}
		return TemporalPreservationGuard.preservation(
				getDialect(),
				jdbcMapping.getJdbcJavaType(),
				jdbcMapping.getJdbcType()
		).instantBasis();
	}

	/// Whether the function is one which the Dialect registered under any of
	/// the given names, which it may have done under a name of its own.
	private boolean isFunctionRegisteredAs(SelfRenderingFunctionSqlAstExpression<?> function, String... registeredAs) {
		final var registry = creationContext.getSessionFactory().getQueryEngine().getSqmFunctionRegistry();
		for ( String key : registeredAs ) {
			final var descriptor = registry.findFunctionDescriptor( key );
			final String name = descriptor instanceof AbstractSqmFunctionDescriptor named
					? named.getName()
					: key;
			if ( name.equals( function.getFunctionName() ) ) {
				return true;
			}
		}
		return false;
	}

	/// Whether the expression is, or computes with, the current date or
	/// time of the database without a time zone.
	private boolean hasCurrentDateOrTimeWithoutZone(SqlAstNode expression) {
		if ( expression instanceof SelfRenderingFunctionSqlAstExpression<?> function ) {
			if ( isFunctionRegisteredAs(
					function,
					"current_timestamp", "current_date", "current_time", "local_datetime", "local_date", "local_time"
			) ) {
				return true;
			}
			for ( var argument : function.getArguments() ) {
				if ( hasCurrentDateOrTimeWithoutZone( argument ) ) {
					return true;
				}
			}
			return false;
		}
		else if ( expression instanceof BinaryArithmeticExpression arithmetic ) {
			return hasCurrentDateOrTimeWithoutZone( arithmetic.getLeftHandOperand() )
				|| hasCurrentDateOrTimeWithoutZone( arithmetic.getRightHandOperand() );
		}
		else {
			return false;
		}
	}

	/// With temporal preservation enabled, reject a comparison which is known
	/// to give a result depending on the time zone of the database session,
	/// or of the server:
	///
	/// - between an instant held as its date and time at UTC, in a column
	///   which knows of no time zone, and an instant held in a column which
	///   itself denotes one, or produced by an expression of such a type,
	///   since the database would read the first in the time zone of its
	///   session;
	/// - between a value held at UTC and the current date or time of the
	///   database, which is in the time zone of its session, where
	///   [#asCurrentInstants] has not replaced it: the current date, the
	///   current time, and anything computed from them. The same is rejected
	///   where the database reads a date and time without a time zone as
	///   being at UTC although its current timestamp is not;
	/// - between an instant and a `LocalDate`, `LocalDateTime` or `LocalTime`,
	///   which denotes no instant. A database whose column itself denotes an
	///   instant would read the date or time in the time zone of its
	///   session. One whose column holds the date and time at UTC would not,
	///   but the same query must not mean something else there.
	///
	/// The elements of tuples, and what a subquery selects, are checked in
	/// pairs.
	private void checkInstantsAreComparable(Expression... operands) {
		if ( !creationContext.getSessionFactory().getSessionFactoryOptions().isTemporalPreservationEnabled() ) {
			return;
		}
		checkInstantBases( List.of( operands ) );
	}

	private void checkInstantBases(List<? extends Expression> operands) {
		// tuples and subqueries are compared element by element
		final List<List<Expression>> rows = new ArrayList<>( operands.size() );
		int size = 1;
		for ( var operand : operands ) {
			for ( var row : comparedRows( operand ) ) {
				rows.add( row );
				size = Math.max( size, row.size() );
			}
		}
		for ( int i = 0; i < size; i++ ) {
			final List<Expression> elements = new ArrayList<>( rows.size() );
			for ( var row : rows ) {
				if ( row.size() == size ) {
					elements.add( row.get( i ) );
				}
			}
			checkInstantBasesOfValues( elements );
		}
	}

	/// What is compared of an operand, as rows of single values: the
	/// elements of a tuple, also of a tuple within it, what each branch of
	/// a subquery selects, or else the operand itself.
	private static List<List<Expression>> comparedRows(Expression operand) {
		final SelectStatement subquery;
		if ( operand instanceof Any any ) {
			subquery = any.getSubquery();
		}
		else if ( operand instanceof Every every ) {
			subquery = every.getSubquery();
		}
		else if ( operand instanceof SelectStatement statement ) {
			subquery = statement;
		}
		else {
			final List<Expression> row = new ArrayList<>();
			addComparedValues( operand, row );
			return List.of( row );
		}
		// a union, intersection or difference selects from each of its branches
		final List<List<Expression>> rows = new ArrayList<>();
		subquery.getQueryPart().visitQuerySpecs( querySpec -> {
			final List<Expression> row = new ArrayList<>();
			for ( var selection : querySpec.getSelectClause().getSqlSelections() ) {
				addComparedValues( selection.getExpression(), row );
			}
			rows.add( row );
		} );
		return rows;
	}

	private static void addComparedValues(Expression expression, List<Expression> values) {
		final var tuple = SqlTupleContainer.getSqlTuple( expression );
		if ( tuple == null
				|| tuple.getExpressions().size() == 1 && tuple.getExpressions().get( 0 ) == expression ) {
			values.add( expression );
		}
		else {
			for ( var element : tuple.getExpressions() ) {
				addComparedValues( element, values );
			}
		}
	}

	private void checkInstantBasesOfValues(List<? extends Expression> operands) {
		TemporalPreservation.InstantBasis first = null;
		boolean anyAtUtc = false;
		boolean anyInstant = false;
		boolean anyCurrentWithoutZone = false;
		boolean anyWithoutZone = false;
		for ( var operand : operands ) {
			if ( hasCurrentDateOrTimeWithoutZone( operand ) ) {
				anyCurrentWithoutZone = true;
				continue;
			}
			final var jdbcMapping = singleJdbcMapping( operand );
			if ( jdbcMapping == null ) {
				continue;
			}
			if ( jdbcMapping.getJdbcJavaType().getJavaTypeClass() == OffsetTime.class ) {
				// held as its time at UTC unless the column has a time zone
				anyAtUtc = anyAtUtc || jdbcMapping.getJdbcType().getDefaultSqlTypeCode() != SqlTypes.TIME_WITH_TIMEZONE;
				continue;
			}
			final var basis = instantBasis( jdbcMapping );
			if ( basis == null ) {
				anyWithoutZone = anyWithoutZone
						|| isWithoutZone( jdbcMapping ) && !currentInstants.contains( operand );
				continue;
			}
			anyInstant = true;
			anyAtUtc = anyAtUtc
					|| basis == TemporalPreservation.InstantBasis.UTC_CONVENTION;
			if ( first == null ) {
				first = basis;
			}
			else if ( first != basis ) {
				throw new SemanticException(
						"Cannot compare an instant stored as its date and time at UTC with an instant of a type"
						+ " which has a time zone: with '" + MappingSettings.TEMPORAL_PRESERVATION
						+ "' enabled the first is stored in a column which knows of no time zone, and the database"
						+ " would compare the two in the time zone of its session; compare with a parameter or a"
						+ " literal instead"
				);
			}
		}
		if ( anyInstant && anyWithoutZone ) {
			throw new SemanticException(
					"Cannot compare an instant with a date or time which has no time zone: with '"
					+ MappingSettings.TEMPORAL_PRESERVATION
					+ "' enabled the result would depend on the time zone in which the database reads the"
					+ " date or time; compare with an instant, with a date and time which has an offset,"
					+ " or with a parameter, instead"
			);
		}
		if ( anyCurrentWithoutZone
				&& ( anyAtUtc
					|| anyInstant && !getDialect().getCurrentTemporalSupport()
							.isLocalDateTimeReadInTimeZoneOfCurrentTimestamp() ) ) {
			throw new SemanticException(
					"Cannot compare a value stored at UTC with the current date or time of the database, which is"
					+ " in the time zone of its session: with '" + MappingSettings.TEMPORAL_PRESERVATION
					+ "' enabled the result would depend on that time zone; compare with 'instant' or"
					+ " 'offset datetime', or with a parameter, instead"
			);
		}
	}

	/// Whether the value is a `LocalDate`, `LocalDateTime` or `LocalTime`,
	/// which denotes no instant.
	private static boolean isWithoutZone(JdbcMapping jdbcMapping) {
		final var javaClass = jdbcMapping.getJdbcJavaType().getJavaTypeClass();
		return javaClass == LocalDate.class || javaClass == LocalDateTime.class || javaClass == LocalTime.class;
	}

	private void handleTypeComparison(InListPredicate inPredicate) {
		if ( inPredicate.getTestExpression() instanceof DiscriminatorPathInterpretation<?> typeExpression ) {
			final var listExpressions = inPredicate.getListExpressions();
			List<EntityTypeLiteral> typeLiterals = new ArrayList<>( listExpressions.size() );
			for ( var listExpression : listExpressions ) {
				if ( listExpression instanceof EntityTypeLiteral typeLiteral ) {
					typeLiterals.add( typeLiteral );
				}
				else {
					typeLiterals = null;
					break;
				}
			}
			handleTypeComparison(
					typeExpression,
					typeLiterals,
					!inPredicate.isNegated()
			);
		}
	}

	private InListPredicate processInSingleParameter(
			SqmInListPredicate<?> sqmPredicate,
			SqmParameter<?> sqmParameter,
			QueryParameterImplementor<?> domainParam,
			QueryParameterBinding<?> domainParamBinding,
			@Nullable ToOneAttributeMapping association) {
		final var fromClauseIndex = fromClauseIndexStack.getCurrent();
		final var testExpression = association != null ? comparisonKey( sqmPredicate.getTestExpression(), association )
				: interpretComparisonOperand( sqmPredicate.getTestExpression(),
						() -> determineValueMapping( sqmParameter, fromClauseIndex ) );
		final var inListPredicate = new InListPredicate(
				testExpression,
				sqmPredicate.isNegated(),
				getBooleanType()
		);

		if ( domainParamBinding.getBindValues().isEmpty() ) {
			final var expressible =
					determineValueMapping( sqmPredicate.getTestExpression(), fromClauseIndex );
			domainParamBinding.setType( (MappingModelExpressible) expressible );
			return inListPredicate;
		}

		inferrableTypeAccessStack.push(
				() -> determineComparisonMapping( testExpression, sqmPredicate.getTestExpression(), fromClauseIndex ) );

		try {
			for ( var value : domainParamBinding.getBindValues() ) {
				final SqmParameter<?> element;
				if ( inListPredicate.getListExpressions().isEmpty() ) {
					element = sqmParameter;
				}
				else {
					element = sqmParameter.copy();
					parameterMapping.addExpansion( domainParam, sqmParameter, element );
				}
				// Expanded lists are translated for each execution. A single list can contain
				// both ordinary entities and proxies whose unique key must be looked up.
				inListPredicate.addExpression( association == null ? consumeSingleSqmParameter( element )
						: parameterKey( element, association,
								AssociationKeyAccess.isAvailable( value, association.getForeignKeyDescriptor().getTargetPart() ) ) );
			}
			return inListPredicate;
		}
		finally {
			inferrableTypeAccessStack.pop();
		}
	}

	@Override
	public InSubQueryPredicate visitInSubQueryPredicate(SqmInSubQueryPredicate<?> predicate) {
		final var testExpression = predicate.getTestExpression();
		final var subQueryExpression = predicate.getSubQueryExpression();
		final Integer selected = subQueryExpression.getTupleLength();
		if ( SqmExpressionHelper.isCompositeTemporal( testExpression )
				&& selected != null
				&& !selected.equals( testExpression.getTupleLength() ) ) {
			throw new SemanticException(
					"Cannot compare '" + ( (SqmPath<?>) testExpression ).getNavigablePath().getFullPath()
					+ "' with the result of a subquery: it is stored in two columns, and the subquery"
					+ " selects " + selected + "; select a value stored the same way, or compare by a predicate"
					+ " in the subquery instead"
			);
		}
		final var fromClauseIndex = fromClauseIndexStack.getCurrent();
		final var sqlTestExpression = interpretComparisonOperand( testExpression,
				() -> determineRequiredMapping( subQueryExpression, fromClauseIndex ) );
		final var inSubQueryPredicate = new InSubQueryPredicate(
				sqlTestExpression,
				(SelectStatement) visitWithInferredType(
						subQueryExpression,
						() -> {
							final var testMapping = determineValueMapping( testExpression, fromClauseIndex );
							final var entityMapping = testMapping instanceof PluralAttributeMapping pluralAttributeMapping
									? pluralAttributeMapping.getElementDescriptor()
									: testMapping;
							// Preserve PK association inference so a UK-based subquery selection
							// cannot fall back to rendering its own foreign key.
							if ( entityMapping instanceof EntityAssociationMapping associationMapping
									&& associationMapping.isReferenceToPrimaryKey() ) {
								return testMapping;
							}
							return sqlTestExpression instanceof EntityValuedPathInterpretation<?> entityPath
									? entityPath.getParameterInferenceMapping()
									: testMapping;
						}
				),
				predicate.isNegated(),
				getBooleanType()
		);
		checkInstantsAreComparable( inSubQueryPredicate.getTestExpression(), inSubQueryPredicate.getSubQuery() );
		return inSubQueryPredicate;
	}

	private BasicType<Boolean> getBooleanType() {
		return getTypeConfiguration().getBasicTypeForJavaType( Boolean.class );
	}

	@Override
	public Object visitBooleanExpressionPredicate(SqmBooleanExpressionPredicate predicate) {
		inferrableTypeAccessStack.push( this::getBooleanType );
		final var sqmExpression = predicate.getBooleanExpression();
		final var booleanExpression = (Expression) visitWithRequiredResult( sqmExpression );
		boolean negated = predicate.isNegated();
		if ( booleanExpression instanceof CaseSearchedExpression caseExpr
				&& sqmExpression instanceof SqmFunction<?> sqmFunction
				&& sqmFunction.getFunctionDescriptor().isPredicate() ) {
			// Functions that are rendered as predicates are always wrapped,
			// so the following unwraps the predicate and returns it directly instead of wrapping once more
			final var sqlPredicate = caseExpr.getWhenFragments().get( 0 ).getPredicate();
			return negated ? new NegatedPredicate( sqlPredicate ) : sqlPredicate;
		}

		inferrableTypeAccessStack.pop();
		if ( booleanExpression instanceof SelfRenderingExpression selfRenderingExpression ) {
			final var sqlPredicate = new SelfRenderingPredicate( selfRenderingExpression );
			return negated ? new NegatedPredicate( sqlPredicate ) : sqlPredicate;
		}
		else {
			final var jdbcMapping = booleanExpression.getExpressionType().getJdbcMapping( 0 );
			if ( jdbcMapping.getValueConverter() != null ) {
				// handle converted booleans (yes-no, etc)
				return new ComparisonPredicate(
						booleanExpression,
						ComparisonOperator.EQUAL,
						new JdbcLiteral<>( jdbcMapping.convertToRelationalValue( !negated ), jdbcMapping )
				);
			}
			return new BooleanExpressionPredicate( booleanExpression, negated, getBooleanType() );
		}
	}

	@Override
	public Object visitExistsPredicate(SqmExistsPredicate predicate) {
		inferrableTypeAccessStack.push( () -> null );
		final var selectStatement = (SelectStatement) visitWithRequiredResult( predicate.getExpression() );
		inferrableTypeAccessStack.pop();
		return new ExistsPredicate( selectStatement, predicate.isNegated(), getBooleanType() );
	}

	@Override
	public SqlAstCreationState getSqlAstCreationState() {
		return this;
	}

	@Override
	public Object visitFullyQualifiedClass(Class<?> namedClass) {
		throw new UnsupportedOperationException();

		// what exactly is the expected end result here?

//		final MetamodelImplementor metamodel = getSessionFactory().getMetamodel();
//		final TypeConfiguration typeConfiguration = getSessionFactory().getTypeConfiguration();
//
//		// see if it is an entity-type
//		final EntityTypeDescriptor entityDescriptor = metamodel.findEntityDescriptor( namedClass );
//		if ( entityDescriptor != null ) {
//			throw new UnsupportedOperationException( "Add support for entity type literals as SqlExpression" );
//		}
//
//
//		final JavaType jtd = typeConfiguration
//				.getJavaTypeRegistry()
//				.getOrMakeJavaDescriptor( namedClass );
	}

	@Override
	public Object visitAsWrapperExpression(AsWrapperSqmExpression<?> sqmExpression) {
		final BasicType<?> basicType;
		final BasicType<?> nodeType = sqmExpression.getNodeType();
		if ( nodeType == null ) {
			assert sqmExpression.getJavaType().isEnum();
			//noinspection unchecked,rawtypes
			basicType = createEnumType( (Class<Enum>) sqmExpression.getJavaType() );
		}
		else {
			basicType = nodeType;
		}
		return new AsWrappedExpression<>(
				(Expression) visitWithRequiredResult( sqmExpression.getExpression() ),
				basicType
		);
	}

	private <E extends Enum<E>> BasicType<E> createEnumType(Class<E> enumClass) {
		final var enumJavaType = new EnumJavaType<>( enumClass );
		final var indicators = getTypeConfiguration().getCurrentBaseSqlTypeIndicators();
		final var jdbcType =
				// we don't know whether to map the enum as ORDINAL or STRING,
				// so just accept the default from the TypeConfiguration, which
				// is usually ORDINAL (the default according to JPA)
				enumJavaType.getRecommendedJdbcType( indicators );
		return getTypeConfiguration().getBasicTypeRegistry().resolve( enumJavaType, jdbcType );
	}

	@Override
	public Object visitNamedExpression(SqmNamedExpression<?> expression) {
		return new AliasedExpression(
				(Expression) visitWithRequiredResult( expression.getExpression() ),
				expression.getName()
		);
	}

	@Override
	public Fetch visitIdentifierFetch(EntityResultGraphNode fetchParent) {
		final var identifierMapping =
				fetchParent.getReferencedMappingContainer().getIdentifierMapping();
		return createFetch( fetchParent, identifierMapping, false );
	}

	private Map.Entry<Integer, List<SqlSelection>> trackedFetchSelections(NavigablePath path) {
		if ( trackedFetchSelectionsForGroup.isEmpty() ) {
			return null;
		}
		final var tracked = trackedFetchSelectionsForGroup.get( path );
		return tracked == null
			&& path instanceof EntityIdentifierNavigablePath identifierPath
			&& identifierPath.getIdentifierAttributeName() != null
				// an 'order by' item refers to the identifier by the name of its attribute
				? trackedFetchSelectionsForGroup.get(
						identifierPath.getParent().append( identifierPath.getIdentifierAttributeName() ) )
				: tracked;
	}

	private static int selectionCount(List<SqlSelection> selections) {
		return selections == null ? 0 : selections.size();
	}

	private Fetch createFetch(FetchParent fetchParent, Fetchable fetchable, Boolean isKeyFetchable) {
		if ( !fetchable.isSelectable() || isFetchOmitted( fetchParent, fetchable, this ) ) {
			return null;
		}
		final var resolvedNavigablePath = fetchParent.resolveNavigablePath( fetchable );
		final var sqlSelectionsToTrack = trackedFetchSelections( resolvedNavigablePath );
		final int sqlSelectionStartIndexForFetch =
				sqlSelectionsToTrack == null
						? -1
						: selectionCount( currentSqlSelectionCollector().getSelections( sqlSelectionsToTrack.getKey() ) );

		final String alias;
		FetchTiming fetchTiming = fetchable.getMappedFetchOptions().getTiming();
		boolean joined = false;
		boolean profileFetchApplied = false;

		final Integer maxDepth = getCreationContext().getMaximumFetchDepth();
		final var fromClauseIndex = getFromClauseIndex();
		final var fetchedJoin = fromClauseIndex.findFetchedJoinByPath( resolvedNavigablePath );

		boolean explicitFetch = false;
		EntityGraphTraversalState.TraversalResult traversalResult = null;

		TableGroup joinedTableGroup = null;

		final NavigablePath fetchablePath;
		if ( fetchedJoin != null ) {
			fetchablePath = fetchedJoin.getNavigablePath();
			// there was an explicit fetch in the SQM
			//		there should be a TableGroupJoin registered for this `fetchablePath` already
			assert fromClauseIndex.getTableGroup( fetchedJoin.getNavigablePath() ) != null;

			if ( fetchedJoin.isFetched() ) {
				fetchTiming = FetchTiming.IMMEDIATE;
			}
			joined = true;
			alias = fetchedJoin.getExplicitAlias();
			explicitFetch = true;

			if ( entityGraphTraversalState != null ) {
				// Still do traverse the entity graph even if we encounter a fetch join
				traversalResult = entityGraphTraversalState.traverse(
						fetchParent,
						fetchable,
						isKeyFetchable
				);
				registerFetchOptions( fetchablePath, traversalResult.getFetchOptions() );
			}
		}
		else {
			// there was not an explicit fetch in the SQM
			alias = null;
			FetchOptions fetchOptions = null;

			if ( !( fetchable instanceof CollectionPart ) ) {
				if ( entityGraphTraversalState != null ) {
					traversalResult = entityGraphTraversalState.traverse( fetchParent, fetchable, isKeyFetchable );
					final var fetchStrategy = traversalResult.getFetchStrategy();
					fetchOptions = traversalResult.getFetchOptions();
					if ( fetchStrategy != null ) {
						fetchTiming = fetchStrategy.getFetchTiming();
						joined = fetchStrategy.isJoined();
						if ( shouldExplicitFetch( maxDepth, fetchable ) ) {
							explicitFetch = true;
						}
					}
				}
				else if ( getLoadQueryInfluencers().hasEnabledFetchProfiles() ) {
					// There is no point in checking the fetch profile if it can't affect this fetchable
//					if ( fetchTiming != FetchTiming.IMMEDIATE || fetchable.incrementFetchDepth() ) {
						final String fetchableRole = fetchable.getNavigableRole().getFullPath();
						for ( String enabledFetchProfileName :
								getLoadQueryInfluencers().getEnabledFetchProfileNames() ) {
							final var enabledFetchProfile =
									getCreationContext().getFetchProfile( enabledFetchProfileName );
							final var profileFetch = enabledFetchProfile.getFetchByRole( fetchableRole );
							if ( profileFetch != null ) {
								profileFetchApplied = true;
								fetchTiming = profileFetch.getTiming();
								joined = fetchTiming == FetchTiming.IMMEDIATE
										&& ( joined || profileFetch.getMethod() == FetchStyle.JOIN );
								if ( profileFetch.getMethod() == FetchStyle.SUBSELECT ) {
									fetchOptions = FetchOptions.of( null, null, null, FetchMethod.BY_SUBQUERY );
								}
								else if ( profileFetch.getMethod() == FetchStyle.NESTED ) {
									fetchOptions = FetchOptions.of( null, null, null, FetchMethod.NESTED );
								}
								if ( shouldExplicitFetch( maxDepth, fetchable ) ) {
									explicitFetch = true;
								}
								if ( currentBagRole != null
										&& fetchable instanceof PluralAttributeMapping pluralAttributeMapping ) {
									final var collectionClassification =
											pluralAttributeMapping.getMappedType()
													.getCollectionSemantics()
													.getCollectionClassification();
									if ( collectionClassification == CollectionClassification.BAG ) {
										// To avoid a MultipleBagFetchException due to fetch profiles in a circular model,
										// we skip join fetching in case we encounter an existing bag role
										joined = false;
									}
								}
							}
//						}
					}
				}
			}

			// lastly, account for any app-defined max-fetch-depth
			if ( maxDepth != null && fetchDepth >= maxDepth ) {
				joined = false;
			}

			// the rows of a subquery are the elements of a collection, a joined collection would repeat them
			if ( joined && subqueryDepth > 0 && fetchable instanceof PluralAttributeMapping ) {
				joined = false;
			}

			if ( joined && fetchable instanceof PluralAttributeMapping ) {
				// A collection is fetched by a join of its own, just as if by a fetch join,
				// and so the join has a path of its own. An implicit join of the collection
				// has the path of the collection, and is a join of the rows of the query,
				// which might not have every element of the collection.
				fetchablePath = collectionFetchPath( resolvedNavigablePath );
			}
			else {
				fetchablePath = resolvedNavigablePath;
			}
			if ( fetchOptions != null ) {
				registerFetchOptions( fetchablePath, fetchOptions );
			}

			if ( joined && fetchable instanceof TableGroupJoinProducer joinProducer ) {
				final boolean profileCollectionFetch = profileFetchApplied
						&& fetchable.asAttributeMapping() != null
						&& fetchable.asAttributeMapping().asPluralAttributeMapping() != null;
				joinedTableGroup = fromClauseIndex.resolveTableGroup(
						fetchablePath,
						np -> {
							// generate the join
							final TableGroup tableGroup;
							final var lhs = fromClauseIndex.getTableGroup( fetchParent.getNavigablePath() );
							final var compatibleTableGroup =
									lhs.findCompatibleJoinedGroup( joinProducer,
											joinProducer.getDefaultSqlAstJoinType( lhs ) );
							final var queryPart = getCurrentSqmQueryPart();
							if ( compatibleTableGroup == null || profileCollectionFetch && preserveQueryRows
									// A join of a collection which is not a fetch cannot be reused for fetching,
									// since its rows are rows of the query, and it might not have every element
									|| joinProducer instanceof PluralAttributeMapping && !compatibleTableGroup.isFetched()
									// If the compatible table group is used in the where clause it cannot be reused for fetching
									|| ( queryPart != null && queryPart.getFirstQuerySpec()
											.whereClauseContains( compatibleTableGroup.getNavigablePath(), this ) ) ) {
								if ( compatibleTableGroup != null && joinProducer instanceof PluralAttributeMapping ) {
									fetchesJoinedCollection = true;
								}
								final var tableGroupJoin = joinProducer.createTableGroupJoin(
										fetchablePath,
										lhs,
										alias,
										null,
										null,
										true,
										false,
										BaseSqmToSqlAstConverter.this
								);
								lhs.addTableGroupJoin( tableGroupJoin );
								tableGroup = tableGroupJoin.getJoinedGroup();
							}
							else {
								tableGroup = compatibleTableGroup;
								if ( joinProducer instanceof PluralAttributeMapping attributeMapping ) {
									final var orderByFragment =
											attributeMapping.getOrderByFragment();
									if ( orderByFragment != null ) {
										applyOrdering( tableGroup, orderByFragment );
									}
									final var manyToManyOrderByFragment =
											attributeMapping.getManyToManyOrderByFragment();
									if ( manyToManyOrderByFragment != null ) {
										applyOrdering( tableGroup, manyToManyOrderByFragment );
									}
								}
							}
							// and return the joined group
							return tableGroup;
						}
				);
				if ( profileCollectionFetch ) {
					profileCollectionFetches.add( joinedTableGroup );
				}
			}
		}

		final boolean incrementFetchDepth = fetchable.incrementFetchDepth();
		try {
			if ( incrementFetchDepth ) {
				fetchDepth++;
			}
			// There is no need to check for circular fetches if this is an explicit fetch
			if ( !explicitFetch && !isResolvingCircularFetch() ) {
				final var biDirectionalFetch =
						fetchable.resolveCircularFetch( fetchablePath, fetchParent, fetchTiming, this );
				if ( biDirectionalFetch != null ) {
					return biDirectionalFetch;
				}
			}
			final var fetch = buildFetch( fetchablePath, fetchParent, fetchable, fetchTiming, joined, alias );

			if ( sqlSelectionsToTrack != null ) {
				final var selections = currentSqlSelectionCollector().getSelections( sqlSelectionsToTrack.getKey() );
				if ( selections != null ) {
					sqlSelectionsToTrack.getValue()
							.addAll( selections.subList( sqlSelectionStartIndexForFetch, selections.size() ) );
				}
			}

			if ( fetch != null && fetch.getTiming() == FetchTiming.IMMEDIATE ) {
				if ( fetchable instanceof TableGroupJoinProducer ) {
					if ( joined && fetchable instanceof PluralAttributeMapping collection ) {
						containsCollectionFetches = true;
						if ( collection.getIndexDescriptor() instanceof EntityCollectionPart key ) {
							registerProjectionUsageFromDescriptor( fromClauseIndex.getTableGroup( fetchablePath ), key );
						}
					}
					if ( joinedTableGroup != null ) {
						final var actualTableGroup =
								joinedTableGroup instanceof PluralTableGroup pluralTableGroup
										? pluralTableGroup.getElementTableGroup()
										: joinedTableGroup;
						final var mappingType =
								actualTableGroup == null
										? null
										: actualTableGroup.getModelPart().getPartMappingType();
						if ( mappingType instanceof EntityMappingType entityMappingType ) {
							registerEntityNameUsage( actualTableGroup, EntityNameUse.PROJECTION,
									entityMappingType.getEntityName(), true );
							if ( entityMappingType.getSuperMappingType() != null ) {
								// A joined table group was created by an enabled entity graph or fetch profile,
								// and it's of an inheritance subtype, so we should apply the discriminator
								getCurrentClauseStack().push( Clause.FROM );
								registerEntityNameUsage( actualTableGroup, EntityNameUse.TREAT,
										entityMappingType.getEntityName() );
								getCurrentClauseStack().pop();
							}
						}
					}
					if ( fetchable instanceof PluralAttributeMapping pluralAttributeMapping ) {
						final var collectionClassification =
								pluralAttributeMapping.getMappedType()
										.getCollectionSemantics()
										.getCollectionClassification();
						if ( collectionClassification == CollectionClassification.BAG ) {
							final var navigableRole = fetchable.getNavigableRole();
							final var bagTableGroup = fromClauseIndex.getTableGroup( fetchablePath );
							// An entity selected more than once fetches its bag just once,
							// from the same join, so only a different join is a second bag
							if ( currentBagRole != null && currentBagTableGroup != bagTableGroup ) {
								throw new MultipleBagFetchException(
										Arrays.asList( currentBagRole,
												navigableRole.getNavigableName() )
								);
							}
							currentBagRole = navigableRole.getNavigableName();
							currentBagTableGroup = bagTableGroup;
						}
					}
				}
			}
			return fetch;
		}
		finally {
			if ( incrementFetchDepth ) {
				fetchDepth--;
			}
			if ( entityGraphTraversalState != null && traversalResult != null ) {
				entityGraphTraversalState.backtrack( traversalResult );
			}
		}
	}

	@Override
	public <R> R withNestedFetchParent(FetchParent fetchParent, Function<FetchParent, R> action) {
		final var processingState = (SqlAstQueryPartProcessingStateImpl) getCurrentProcessingState();
		final var nestingFetchParent = processingState.getNestingFetchParent();
		processingState.setNestingFetchParent( fetchParent );
		final R result = action.apply( fetchParent );
		processingState.setNestingFetchParent( nestingFetchParent );
		return result;
	}

	@Override
	public <R> R withSubquery(QuerySpec subquery, Supplier<R> action) {
		pushProcessingState( new SqlAstQueryPartProcessingStateImpl(
				subquery,
				getCurrentProcessingState(),
				this,
				currentClauseStack::getCurrent,
				true
		) );
		subqueryDepth++;
		try {
			return action.get();
		}
		finally {
			subqueryDepth--;
			popProcessingStateStack();
		}
	}

	@Override
	public boolean isInSubquery() {
		return subqueryDepth > 0;
	}

	@Override
	@Internal
	public ImmutableFetchList visitFetches(FetchParent fetchParent) {
		final var referencedMappingContainer = fetchParent.getReferencedMappingContainer();
		final int keySize = referencedMappingContainer.getNumberOfKeyFetchables();
		final int size = referencedMappingContainer.getNumberOfFetchables();
		final var fetches = new ImmutableFetchList.Builder( referencedMappingContainer );
		for ( int i = 0; i < keySize; i++ ) {
			final var fetch = createFetch( fetchParent,
					referencedMappingContainer.getKeyFetchable( i ), true );
			if ( fetch != null ) {
				fetches.add( fetch );
			}
		}
		for ( int i = 0; i < size; i++ ) {
			final var fetch = createFetch( fetchParent,
					referencedMappingContainer.getFetchable( i ), false );
			if ( fetch != null ) {
				fetches.add( fetch );
			}
		}
		return fetches.build();
	}

	private boolean shouldExplicitFetch(Integer maxDepth, Fetchable fetchable) {
		// Forcing the value of explicitFetch to true will disable the fetch circularity check and
		// for already visited association or collection this will cause a StackOverflow if maxFetchDepth is null, see HHH-15391.
		if ( maxDepth != null ) {
			return true;
		}
		else if ( fetchable instanceof ToOneAttributeMapping toOneAttributeMapping ) {
			return !isAssociationKeyVisited( toOneAttributeMapping.getForeignKeyDescriptor().getAssociationKey() );
		}
		else if ( fetchable instanceof PluralAttributeMapping pluralAttributeMapping ) {
			return !isAssociationKeyVisited( pluralAttributeMapping.getKeyDescriptor().getAssociationKey() );
		}
		else {
			return true;
		}
	}

	private Fetch buildFetch(
			NavigablePath fetchablePath,
			FetchParent fetchParent,
			Fetchable fetchable,
			FetchTiming fetchTiming,
			boolean joined,
			String alias) {
		// fetch has access to its parent in addition to the parent having its fetches.
		//
		// we could sever the parent -> fetch link ... it would not be "seen" while walking
		// but it would still have access to its parent info - and be able to access its
		// "initializing" state as part of AfterLoadAction

		try {
			return fetchParent.generateFetchableFetch(
					fetchable,
					fetchablePath,
					fetchTiming,
					joined,
					alias,
					this
			);
		}
		catch (RuntimeException e) {
			throw new HibernateException(
					String.format(
							Locale.ROOT,
							"Could not generate fetch : %s -> %s",
							fetchParent.getNavigablePath(),
							fetchable.getFetchableName()
					),
					e
			);
		}
	}
//
//	private void applyOrdering(TableGroup tableGroup, PluralAttributeMapping pluralAttributeMapping) {
//		if ( pluralAttributeMapping.getOrderByFragment() != null ) {
//			applyOrdering( tableGroup, pluralAttributeMapping.getOrderByFragment() );
//		}
//
//		if ( pluralAttributeMapping.getManyToManyOrderByFragment() != null ) {
//			applyOrdering( tableGroup, pluralAttributeMapping.getManyToManyOrderByFragment() );
//		}
//	}

	@Override
	public void applyOrdering(TableGroup tableGroup, OrderByFragment orderByFragment) {
		if ( currentQuerySpec().isRoot() ) {
			if ( orderByFragments == null ) {
				orderByFragments = new ArrayList<>();
			}
			orderByFragments.add( new AbstractMap.SimpleEntry<>( orderByFragment, tableGroup ) );
		}
	}

	@Override
	public <S, M> M resolveMetadata(S source, Function<S, M> producer ) {
		//noinspection unchecked
		return (M) metadata.computeIfAbsent( new MetadataKey<>( source, producer ), k -> producer.apply( source ) );
	}

	static class MetadataKey<S, M> {
		private final S source;
		private final Function<S, M> producer;

		public MetadataKey(S source, Function<S, M> producer) {
			this.source = source;
			this.producer = producer;
		}

		@Override
		public boolean equals(Object object) {
			if ( this == object ) {
				return true;
			}
			else if ( object == null ) {
				return false;
			}
			else if ( !(object instanceof MetadataKey<?, ?> that) ) {
				return false;
			}
			else {
				return source.equals( that.source )
					&& producer.equals( that.producer );
			}
		}

		@Override
		public int hashCode() {
			int result = source.hashCode();
			result = 31 * result + producer.hashCode();
			return result;
		}
	}

	@Override
	public boolean isResolvingCircularFetch() {
		return resolvingCircularFetch;
	}

	@Override
	public void setResolvingCircularFetch(boolean resolvingCircularFetch) {
		this.resolvingCircularFetch = resolvingCircularFetch;
	}

	@Override
	public ForeignKeyDescriptor.Nature getCurrentlyResolvingForeignKeyPart() {
		return currentlyResolvingForeignKeySide;
	}

	@Override
	public void setCurrentlyResolvingForeignKeyPart(ForeignKeyDescriptor.Nature currentlyResolvingForeignKeySide) {
		this.currentlyResolvingForeignKeySide = currentlyResolvingForeignKeySide;
	}

	@Override
	public void registerFetchOptions(NavigablePath fetchablePath, FetchOptions fetchOptions) {
		if ( fetchOptions.hasOptions() ) {
			if ( this.fetchOptions == null ) {
				this.fetchOptions = new HashMap<>();
			}
			this.fetchOptions.put( fetchablePath, fetchOptions );
		}
	}

	@Override
	public FetchOptions getFetchOptions(NavigablePath fetchablePath) {
		return fetchOptions == null ? FetchOptions.NONE : fetchOptions.getOrDefault( fetchablePath, FetchOptions.NONE );
	}

	private static class DelegatingSqmAliasedNodeCollector
			implements SqlExpressionResolver, SqmAliasedNodeCollector {

		private final SqlExpressionResolver delegate;
		private SqmAliasedNodeCollector sqmAliasedNodeCollector;

		public DelegatingSqmAliasedNodeCollector(SqlExpressionResolver delegate) {
			this.delegate = delegate;
		}

		@Override
		public void next() {
			throw new UnsupportedOperationException();
		}

		@Override
		public List<SqlSelection> getSelections(int position) {
			return sqmAliasedNodeCollector.getSelections( position );
		}

		@Override
		public Expression resolveSqlExpression(ColumnReferenceKey key, Function<SqlAstProcessingState, Expression> creator) {
			return delegate.resolveSqlExpression( key, creator );
		}

		@Override
		public SqlSelection resolveSqlSelection(
				Expression expression,
				JavaType<?> javaType,
				@Nullable FetchParent fetchParent,
				TypeConfiguration typeConfiguration) {
			return delegate.resolveSqlSelection( expression, javaType, fetchParent, typeConfiguration );
		}

		public void setSqmAliasedNodeCollector(SqmAliasedNodeCollector sqmAliasedNodeCollector) {
			this.sqmAliasedNodeCollector = sqmAliasedNodeCollector;
		}
	}

	private static class SqmAliasedNodePositionTracker implements SqlExpressionResolver, SqmAliasedNodeCollector {
		private final SqlExpressionResolver delegate;
		private final List<SqlSelection>[] sqlSelectionsForSqmSelection;
		private int index = -1;

		public SqmAliasedNodePositionTracker(SqlExpressionResolver delegate, SqmQuerySpec<?> sqmQuerySpec) {
			this( delegate, countSqmSelections( sqmQuerySpec ) );
		}

		public SqmAliasedNodePositionTracker(SqlExpressionResolver delegate, int sqmSelections) {
			this.delegate = delegate;
			//noinspection unchecked
			this.sqlSelectionsForSqmSelection = new List[sqmSelections];
		}

		private static int countSqmSelections(SqmQuerySpec<?> sqmQuerySpec) {
			final var selections = sqmQuerySpec.getSelectClause().getSelections();
			if ( selections.isEmpty() ) {
				assert sqmQuerySpec.getFromClause().getRoots().size() == 1;
				return 1;
			}
			else {
				return countIndividualSelections( selections );
			}
		}

		private static int countIndividualSelections(List<? extends SqmAliasedNode<?>> selections) {
			int offset = 0;
			for ( int i = 0; i < selections.size(); i++ ) {
				final var selectableNode = selections.get( i ).getSelectableNode();
				if ( selectableNode instanceof SqmDynamicInstantiation<?> dynamicInstantiation ) {
					offset += countIndividualSelections( dynamicInstantiation.getArguments() );
				}
				else if ( selectableNode instanceof SqmJpaCompoundSelection<?> compoundSelection ) {
					for ( var node : compoundSelection.getSelectionItems() ) {
						if ( node instanceof SqmDynamicInstantiation<?> dynamicInstantiation ) {
							offset += countIndividualSelections( dynamicInstantiation.getArguments() );
						}
						else {
							offset += 1;
						}
					}
				}
				else {
					offset += 1;
				}
			}
			return offset;
		}

		@Override
		public void next() {
			index++;
		}

		@Override
		public List<SqlSelection> getSelections(int position) {
			return sqlSelectionsForSqmSelection[ position ];
		}

		@Override
		public Expression resolveSqlExpression(ColumnReferenceKey key, Function<SqlAstProcessingState, Expression> creator) {
			return delegate.resolveSqlExpression( key, creator );
		}

		@Override
		public SqlSelection resolveSqlSelection(
				Expression expression,
				JavaType<?> javaType,
				@Nullable FetchParent fetchParent,
				TypeConfiguration typeConfiguration) {
			final var selection =
					delegate.resolveSqlSelection( expression, javaType, fetchParent, typeConfiguration );
			var sqlSelectionList = sqlSelectionsForSqmSelection[index];
			if ( sqlSelectionList == null ) {
				sqlSelectionsForSqmSelection[index] = sqlSelectionList = new ArrayList<>();
			}
			sqlSelectionList.add( selection );
			return selection;
		}
	}

	@Override
	public List<Expression> expandSelfRenderingFunctionMultiValueParameter(SqmParameter<?> sqmParameter) {
		assert sqmParameter.allowMultiValuedBinding();
		final var domainParam = parameterMapping.getQueryParameter( sqmParameter );
		final var domainParamBinding = domainParameterBindings.getBinding( domainParam );

		final var bindValues = domainParamBinding.getBindValues();
		final int bindValuesSize = bindValues.size();
		final List<Expression> result = new ArrayList<>( bindValuesSize );

		boolean first = true;
		for ( int i = 0; i < bindValuesSize; i++ ) {
			final SqmParameter<?> sqmParamToConsume;
			// for each bind value create an "expansion"
			if ( first ) {
				sqmParamToConsume = sqmParameter;
				first = false;
			}
			else {
				sqmParamToConsume = sqmParameter.copy();
				parameterMapping.addExpansion( domainParam, sqmParameter, sqmParamToConsume );
			}
			result.add( consumeSingleSqmParameter( sqmParamToConsume ) );
		}
		return result;
	}

	private static JdbcMappingContainer highestPrecedence(JdbcMappingContainer type1, JdbcMappingContainer type2) {
		if ( type1 == null ) {
			return type2;
		}
		else if ( type2 == null ) {
			return type1;
		}
		else if ( type1 instanceof ModelPart ) {
			return type1;
		}
		else if ( type2 instanceof ModelPart ) {
			return type2;
		}
		else {
			// todo (6.0) : we probably want a precedence based on generic resolutions such as those based on Serializable
			// todo (6.0) : anything else to consider?
			return type1;
		}
	}

	private static class CteContainerImpl implements CteContainer {
		private final CteContainer parent;
		private final Map<String, CteStatement> cteStatements;
		private final Map<String, CteObject> cteObjects;

		public CteContainerImpl(CteContainer parent) {
			this.parent = parent;
			this.cteStatements = new LinkedHashMap<>();
			this.cteObjects = new LinkedHashMap<>();
		}

		@Override
		public Map<String, CteStatement> getCteStatements() {
			return cteStatements;
		}

		@Override
		public CteStatement getCteStatement(String cteLabel) {
			final var cteStatement = cteStatements.get( cteLabel );
			return cteStatement == null && parent != null
					? parent.getCteStatement( cteLabel )
					: cteStatement;
		}

		@Override
		public void addCteStatement(CteStatement cteStatement) {
			final String tableExpression = cteStatement.getCteTable().getTableExpression();
			if ( cteStatements.putIfAbsent( tableExpression, cteStatement ) != null ) {
				throw new IllegalArgumentException( "A CTE with the label " + tableExpression + " already exists" );
			}
		}

		@Override
		public Map<String, CteObject> getCteObjects() {
			return cteObjects;
		}

		@Override
		public CteObject getCteObject(String cteObjectName) {
			final var cteObject = cteObjects.get( cteObjectName );
			return cteObject == null && parent != null
					? parent.getCteObject( cteObjectName )
					: cteObject;
		}

		@Override
		public void addCteObject(CteObject cteObject) {
			if ( cteObjects.putIfAbsent( cteObject.getName(), cteObject ) != null ) {
				throw new IllegalArgumentException( "A CTE object with the name " + cteObject.getName() + " already exists" );
			}
		}
	}

	@Override
	public boolean registerVisitedAssociationKey(AssociationKey associationKey) {
		return visitedAssociationKeys.add( associationKey );
	}

	@Override
	public void removeVisitedAssociationKey(AssociationKey associationKey) {
		visitedAssociationKeys.remove( associationKey );
	}

	@Override
	public boolean isAssociationKeyVisited(AssociationKey associationKey) {
		return visitedAssociationKeys.contains( associationKey );
	}

	@Override
	public boolean isRegisteringVisitedAssociationKeys() {
		/*
			We need to avoid loops in case of eager self-referencing associations

				E.g.
				@NamedEntityGraphs({
				@NamedEntityGraph(
						name = "User.overview",
						attributeNodes = { @NamedAttributeNode("name") })
				})
				class Sample {

					@ManyToOne
					Sample parent;

					String name;
				}

				TypedQuery<Sample> query = entityManager.createQuery(
							"select s from Sample s",
							Sample.class
					);
				query.setHint( SpecHints.HINT_SPEC_LOAD_GRAPH, entityGraph );

			 */
		return creationContext.getMaximumFetchDepth() == null
			&& ( entityGraphTraversalState != null || getLoadQueryInfluencers().hasEnabledFetchProfiles() );
	}

}
