package org.hibernate.orm.test.where.annotations;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import org.hibernate.annotations.Filter;
import org.hibernate.annotations.FilterDef;
import org.hibernate.annotations.ParamDef;
import org.hibernate.testing.jdbc.SQLStatementInspector;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
/**
 * Label has many Translations, unique per (label, language); with a language filter
 * enabled, Label.myTranslation is the single translation in that language.
 */
@DomainModel(annotatedClasses = {FilteredOneToOneExplicitAliasTest.Label.class, FilteredOneToOneExplicitAliasTest.Translation.class})
@SessionFactory(useCollectingStatementInspector = true)
public class FilteredOneToOneExplicitAliasTest {
	@BeforeEach
	void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			long tid = 0;
			// English texts sort a < b < c for labels 3, 2, 1; Dutch texts sort the other way round
			String[][] texts = {{"c-en", "x-nl"}, {"b-en", "y-nl"}, {"a-en", "z-nl"}};
			for ( int i = 0; i < 3; i++ ) {
				Label label = new Label();
				label.id = (long) i + 1;
				session.persist( label );
				session.persist( new Translation( ++tid, label, "en", texts[i][0] ) );
				session.persist( new Translation( ++tid, label, "nl", texts[i][1] ) );
			}
		} );
	}
	@AfterEach
	void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}
	@Test
	void findWithLanguageFilter(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.enableFilter( "language" ).setParameter( "lang", "en" );
			assertEquals( "c-en", session.find( Label.class, 1L ).myTranslation.text );
		} );
		scope.inTransaction( session -> {
			session.enableFilter( "language" ).setParameter( "lang", "nl" );
			Label label = session.find( Label.class, 1L );
			assertEquals( "x-nl", label.myTranslation.text );
			assertEquals( 2, label.translations.size() );
		} );
	}
	@Test
	void multipleFiltersOnSameAssociation(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.enableFilter( "language" ).setParameter( "lang", "en" );
			session.enableFilter( "textContains" ).setParameter( "pattern", "c%" );
			Label label = session.find( Label.class, 1L );
			assertEquals( "c-en", label.myTranslation.text );
		} );
	}
	@Test
	void orderByTranslationWithPaging(SessionFactoryScope scope) {
		final SQLStatementInspector inspector = scope.getCollectingStatementInspector();
		scope.inTransaction( session -> {
			session.enableFilter( "language" ).setParameter( "lang", "en" );
			inspector.clear();
			List<Label> labels = session.createSelectionQuery(
							"select l from LabelX_HHH2824 l left join fetch l.myTranslation t order by t.text", Label.class )
					.setMaxResults( 2 )
					.getResultList();
			String sql = inspector.getSqlQueries().get( 0 );
			assertTrue( sql.toLowerCase().contains( ".lang_code" ), "filter should reference language column" );
			assertFalse( sql.toLowerCase().contains( " alias." ), "{alias} placeholder must be replaced, not literal" );
			List<String> texts = new ArrayList<>();
			labels.forEach( l -> texts.add( l.myTranslation.text ) );
			assertEquals( List.of( "a-en", "b-en" ), texts );
			assertEquals( 1, inspector.getSqlQueries().size(), "one statement, translation fetched by the join" );
		} );
		scope.inTransaction( session -> {
			session.enableFilter( "language" ).setParameter( "lang", "nl" );
			List<Label> labels = session.createSelectionQuery(
							"select l from LabelX_HHH2824 l left join fetch l.myTranslation t order by t.text", Label.class )
					.setMaxResults( 2 )
					.getResultList();
			List<String> texts = new ArrayList<>();
			labels.forEach( l -> texts.add( l.myTranslation.text ) );
			assertEquals( List.of( "x-nl", "y-nl" ), texts );
		} );
	}
	@Test
	void manyToOneFilterWithExplicitAlias(SessionFactoryScope scope) {
		final SQLStatementInspector inspector = scope.getCollectingStatementInspector();
		scope.inTransaction( session -> {
			session.enableFilter( "labelId" ).setParameter( "id", 2L );
			inspector.clear();
			List<Translation> translations = session.createSelectionQuery(
							"select t from TranslationX_HHH2824 t join fetch t.label l order by t.id", Translation.class )
					.getResultList();
			String sql = inspector.getSqlQueries().get( 0 );
			assertTrue( sql.toLowerCase().contains( ".id" ), "filter should reference id column" );
			assertFalse( sql.toLowerCase().contains( " alias." ), "{alias} placeholder must be replaced, not literal" );
			assertEquals( 2, translations.size(), "two translations for label 2" );
			translations.forEach( t -> assertEquals( 2L, t.label.id ) );
		} );
	}
	@Entity(name = "LabelX_HHH2824")
	@Table(name = "LabelX_HHH2824")
	@FilterDef(name = "language", parameters = @ParamDef(name = "lang", type = String.class))
	@FilterDef(name = "textContains", parameters = @ParamDef(name = "pattern", type = String.class))
	@FilterDef(name = "labelId", parameters = @ParamDef(name = "id", type = Long.class))
	public static class Label {
		@Id
		Long id;
		@OneToMany(mappedBy = "label")
		Collection<Translation> translations;
		@OneToOne(mappedBy = "label")
		@Filter(name = "language", deduceAliasInjectionPoints = false, condition = "{alias}.lang_code = :lang")
		@Filter(name = "textContains", deduceAliasInjectionPoints = false, condition = "{alias}.text like :pattern")
		Translation myTranslation;
	}
	@Entity(name = "TranslationX_HHH2824")
	@Table(name = "TranslationX_HHH2824",
			uniqueConstraints = @UniqueConstraint(columnNames = {"label_id", "lang_code"}))
	public static class Translation {
		@Id
		Long id;
		@ManyToOne
		@JoinColumn(name = "label_id")
		@Filter(name = "labelId", deduceAliasInjectionPoints = false, condition = "{alias}.id = :id")
		Label label;
		// "language" is an ANSI SQL keyword, which dialects that auto-quote keywords render quoted,
		// while the column name in the filter condition is not quoted
		@Column(name = "lang_code")
		String language;
		String text;
		Translation() {
		}
		Translation(Long id, Label label, String language, String text) {
			this.id = id;
			this.label = label;
			this.language = language;
			this.text = text;
		}
	}
}
