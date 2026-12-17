package org.hibernate.orm.test.map;

import java.io.Serializable;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MapKey;
import jakarta.persistence.OneToMany;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;

@DomainModel(
	annotatedClasses = {
		MapKeyIdClassTest.Article.class,
		MapKeyIdClassTest.ArticleText.class,
		MapKeyIdClassTest.Language.class
	}
)
@SessionFactory
@Jira( "https://hibernate.atlassian.net/browse/HHH-20844" )
public class MapKeyIdClassTest {

	@AfterEach
	void tearDown(SessionFactoryScope scope) {
		scope.getSessionFactory().getSchemaManager().truncate();
	}

	@Test
	public void testMapKeyWithIdClass(SessionFactoryScope scope) {
		scope.inTransaction(
			session -> {
				Language english = new Language();
				english.setCode( "en" );
				english.country = "US";
				session.persist( english );

				Article article = new Article();
				article.setId( 1L );

				ArticleText text = new ArticleText();
				text.setId( 1L );
				text.setArticle( article );
				text.setLanguage( english );
				text.setContent( "English content" );

				article.getTexts().put( english, text );
				session.persist( article );
			}
		);

		scope.inTransaction(
			session -> {
				Article article = session.find( Article.class, 1L );
				assertEquals( 1, article.getTexts().size() );
				Language key = session.find( Language.class, new LanguageId( "en", "US" ) );
				ArticleText text = article.getTexts().get( key );
				assertNotNull( text );
				assertEquals( "English content", text.getContent() );
				assertSame( key, text.getLanguage() );
				assertSame( article, text.getArticle() );
			}
		);
	}

	@Entity( name = "Article" )
	public static class Article {
		@Id
		private Long id;

		@OneToMany( mappedBy = "article", cascade = CascadeType.ALL )
		@MapKey( name = "language" )
		private Map<Language, ArticleText> texts = new HashMap<>();

		public Long getId() {
			return id;
		}

		public void setId(Long id) {
			this.id = id;
		}

		public Map<Language, ArticleText> getTexts() {
			return texts;
		}

		public void setTexts(Map<Language, ArticleText> texts) {
			this.texts = texts;
		}
	}

	@Entity( name = "ArticleText" )
	public static class ArticleText {
		@Id
		private Long id;

		@ManyToOne
		private Article article;

		@ManyToOne
		private Language language;

		private String content;

		public Long getId() {
			return id;
		}

		public void setId(Long id) {
			this.id = id;
		}

		public Article getArticle() {
			return article;
		}

		public void setArticle(Article article) {
			this.article = article;
		}

		public Language getLanguage() {
			return language;
		}

		public void setLanguage(Language language) {
			this.language = language;
		}

		public String getContent() {
			return content;
		}

		public void setContent(String content) {
			this.content = content;
		}
	}

	@Entity( name = "Language" )
	@IdClass( LanguageId.class )
	public static class Language {
		@Id
		private String code;

		@Id
		private String country;

		public String getCode() {
			return code;
		}

		public void setCode(String code) {
			this.code = code;
		}
	}

	public static class LanguageId implements Serializable {
		private String code;
		private String country;

		public LanguageId() {
		}

		public LanguageId(String code, String country) {
			this.code = code;
			this.country = country;
		}

		public String getCode() {
			return code;
		}

		public void setCode(String code) {
			this.code = code;
		}

		@Override
		public boolean equals(Object o) {
			if ( this == o ) {
				return true;
			}
			if ( o == null || getClass() != o.getClass() ) {
				return false;
			}
			LanguageId that = (LanguageId) o;
			return Objects.equals( code, that.code ) && Objects.equals( country, that.country );
		}

		@Override
		public int hashCode() {
			return Objects.hash( code, country );
		}
	}
}
