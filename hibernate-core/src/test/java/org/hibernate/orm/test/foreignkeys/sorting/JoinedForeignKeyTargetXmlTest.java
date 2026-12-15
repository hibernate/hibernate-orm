package org.hibernate.orm.test.foreignkeys.sorting;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;

/// Run the target correspondence contract from metadata-complete orm.xml.
///
/// @author Steve Ebersole
@DomainModel(xmlMappings = "org/hibernate/orm/test/foreignkeys/sorting/JoinedForeignKeyTarget.orm.xml")
@SessionFactory
@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
class JoinedForeignKeyTargetXmlTest extends JoinedForeignKeyTargetTest {
}
