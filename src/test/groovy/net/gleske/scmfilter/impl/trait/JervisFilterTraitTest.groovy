/*
    Copyright 2014-2026 Sam Gleske

    Permission is hereby granted, free of charge, to any person obtaining a
    copy of this software and associated documentation files (the "Software"),
    to deal in the Software without restriction, including without limitation
    the rights to use, copy, modify, merge, publish, distribute, sublicense,
    and/or sell copies of the Software, and to permit persons to whom the
    Software is furnished to do so, subject to the following conditions:

    The above copyright notice and this permission notice shall be included in
    all copies or substantial portions of the Software.

    THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
    IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
    FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
    AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
    LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING
    FROM, OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER
    DEALINGS IN THE SOFTWARE.
 */
package net.gleske.scmfilter.impl.trait

import static org.junit.jupiter.api.Assertions.assertEquals
import static org.junit.jupiter.api.Assertions.assertFalse
import static org.junit.jupiter.api.Assertions.assertTrue

import net.gleske.jervis.remotes.GitHubGraphQL

import edu.umd.cs.findbugs.annotations.NonNull
import jenkins.scm.api.SCMHead
import jenkins.scm.api.SCMHeadOrigin
import jenkins.scm.api.mixin.ChangeRequestSCMHead
import jenkins.scm.api.mixin.TagSCMHead
import jenkins.scm.api.trait.SCMHeadPrefilter
import org.jenkinsci.plugins.github_branch_source.BranchSCMHead
import org.jenkinsci.plugins.github_branch_source.GitHubSCMSource
import org.jenkinsci.plugins.github_branch_source.GitHubSCMSourceContext
import org.junit.jupiter.api.Test

class JervisFilterTraitTest {

    private static class TestPullRequestHead extends SCMHead implements ChangeRequestSCMHead {
        private final String prId
        private final SCMHead targetHead

        TestPullRequestHead(String prId, String targetBranch) {
            super("PR-${prId}")
            this.prId = prId
            this.targetHead = new BranchSCMHead(targetBranch)
        }

        @Override
        @NonNull
        String getId() {
            return prId
        }

        @Override
        @NonNull
        SCMHead getTarget() {
            return targetHead
        }

        @Override
        @NonNull
        SCMHeadOrigin getOrigin() {
            return SCMHeadOrigin.DEFAULT
        }
    }

    private static class TestTagHead extends SCMHead implements TagSCMHead {
        TestTagHead(String name) {
            super(name)
        }

        @Override
        long getTimestamp() {
            return 0L
        }
    }

    private static class StubGitHubGraphQL extends GitHubGraphQL {
        final List<String> queries = []
        private final Closure<Map> responder

        StubGitHubGraphQL(Closure<Map> responder) {
            this.responder = responder
        }

        @Override
        Map sendGQL(String graphql, String variables = '', String http_method = 'POST', Map http_headers = [:]) {
            queries << graphql
            return responder.call(graphql, queries.size())
        }
    }

    private static class TestableJervisFilterTrait extends JervisFilterTrait {
        private final GitHubGraphQL stubClient

        TestableJervisFilterTrait(String yamlFileName, GitHubGraphQL stubClient) {
            super(yamlFileName)
            this.stubClient = stubClient
        }

        @Override
        protected GitHubGraphQL createGitHubGraphQL(GitHubSCMSource source) {
            return stubClient
        }
    }

    private static SCMHeadPrefilter buildPrefilter(JervisFilterTrait filterTrait) {
        GitHubSCMSourceContext context = new GitHubSCMSourceContext(null, null)
        filterTrait.decorateContext(context)
        List<SCMHeadPrefilter> prefilters = context.prefilters()
        assertEquals(1, prefilters.size())
        return prefilters[0]
    }

    private static GitHubSCMSource createSource() {
        return new GitHubSCMSource('octocat', 'hello-world', 'https://github.com/octocat/hello-world', false)
    }

    @Test
    void testStackedPrAllowedWhenStackBaseMatchesBranchesOnly() {
        String yaml = '''
branches:
  only:
    - main
'''
        StubGitHubGraphQL client = new StubGitHubGraphQL({ String q, int call ->
            [
                data: [
                    repository: [
                        jervisYaml0: [text: yaml],
                        pullRequest: [stack: [baseRefName: 'main']]
                    ]
                ]
            ]
        })
        SCMHeadPrefilter prefilter = buildPrefilter(new TestableJervisFilterTrait('.jervis.yml', client))

        boolean excluded = prefilter.isExcluded(createSource(), new TestPullRequestHead('42', 'feat-part-1'))

        assertFalse(excluded)
        assertEquals(1, client.queries.size())
        assertTrue(client.queries[0].contains('refs/pull/42/head:.jervis.yml'))
        assertTrue(client.queries[0].contains('pullRequest(number: 42)'))
        assertTrue(client.queries[0].contains('baseRefName'))
    }

    @Test
    void testStackedPrAllowedWhenStackBaseMatchesRegex() {
        String yaml = '''
branches:
  only:
    - main
    - /^[.0-9]+-hotfix$/
'''
        StubGitHubGraphQL client = new StubGitHubGraphQL({ String q, int call ->
            [
                data: [
                    repository: [
                        jervisYaml0: [text: yaml],
                        pullRequest: [stack: [baseRefName: '1.2-hotfix']]
                    ]
                ]
            ]
        })
        SCMHeadPrefilter prefilter = buildPrefilter(new TestableJervisFilterTrait('.jervis.yml', client))

        assertFalse(prefilter.isExcluded(createSource(), new TestPullRequestHead('43', 'hotfix-part-1')))
    }

    @Test
    void testStackedPrExcludedWhenStackBaseDoesNotMatchBranchesOnly() {
        String yaml = '''
branches:
  only:
    - main
'''
        StubGitHubGraphQL client = new StubGitHubGraphQL({ String q, int call ->
            [
                data: [
                    repository: [
                        jervisYaml0: [text: yaml],
                        pullRequest: [stack: [baseRefName: 'experimental']]
                    ]
                ]
            ]
        })
        SCMHeadPrefilter prefilter = buildPrefilter(new TestableJervisFilterTrait('.jervis.yml', client))

        assertTrue(prefilter.isExcluded(createSource(), new TestPullRequestHead('44', 'feat-part-1')))
    }

    @Test
    void testStackedPrExcludedWhenStackBaseMatchesBranchesExcept() {
        String yaml = '''
branches:
  except:
    - legacy
'''
        StubGitHubGraphQL client = new StubGitHubGraphQL({ String q, int call ->
            [
                data: [
                    repository: [
                        jervisYaml0: [text: yaml],
                        pullRequest: [stack: [baseRefName: 'legacy']]
                    ]
                ]
            ]
        })
        SCMHeadPrefilter prefilter = buildPrefilter(new TestableJervisFilterTrait('.jervis.yml', client))

        assertTrue(prefilter.isExcluded(createSource(), new TestPullRequestHead('45', 'feat-part-1')))
    }

    @Test
    void testNonStackedPrUsesOwnTargetBranch() {
        String yaml = '''
branches:
  only:
    - main
'''
        StubGitHubGraphQL client = new StubGitHubGraphQL({ String q, int call ->
            [
                data: [
                    repository: [
                        jervisYaml0: [text: yaml],
                        pullRequest: [stack: null]
                    ]
                ]
            ]
        })
        SCMHeadPrefilter prefilter = buildPrefilter(new TestableJervisFilterTrait('.jervis.yml', client))

        assertFalse(prefilter.isExcluded(createSource(), new TestPullRequestHead('50', 'main')))
        assertTrue(prefilter.isExcluded(createSource(), new TestPullRequestHead('51', 'feature-a')))
    }

    @Test
    void testBranchDoesNotQueryPullRequestStack() {
        String yaml = '''
branches:
  only:
    - main
'''
        StubGitHubGraphQL client = new StubGitHubGraphQL({ String q, int call ->
            [
                data: [
                    repository: [
                        jervisYaml0: [text: yaml]
                    ]
                ]
            ]
        })
        SCMHeadPrefilter prefilter = buildPrefilter(new TestableJervisFilterTrait('.jervis.yml', client))

        assertFalse(prefilter.isExcluded(createSource(), new BranchSCMHead('main')))
        assertTrue(prefilter.isExcluded(createSource(), new BranchSCMHead('feature-a')))
        assertEquals(2, client.queries.size())
        assertFalse(client.queries[0].contains('pullRequest'))
        assertFalse(client.queries[1].contains('pullRequest'))
    }

    @Test
    void testTagDoesNotQueryPullRequestStack() {
        String yaml = '''
tags:
  only:
    - /v[.0-9]+/
'''
        StubGitHubGraphQL client = new StubGitHubGraphQL({ String q, int call ->
            [
                data: [
                    repository: [
                        jervisYaml0: [text: yaml]
                    ]
                ]
            ]
        })
        SCMHeadPrefilter prefilter = buildPrefilter(new TestableJervisFilterTrait('.jervis.yml', client))

        assertFalse(prefilter.isExcluded(createSource(), new TestTagHead('v1.2.3')))
        assertEquals(1, client.queries.size())
        assertFalse(client.queries[0].contains('pullRequest'))
    }

    @Test
    void testFallbackWhenStackFieldUnsupportedBySchema() {
        String yaml = '''
branches:
  only:
    - main
'''
        StubGitHubGraphQL client = new StubGitHubGraphQL({ String q, int call ->
            if(q.contains('pullRequest')) {
                return [
                    errors: [
                        [
                            path: ['query', 'repository', 'pullRequest', 'stack'],
                            extensions: [
                                code: 'undefinedField',
                                typeName: 'PullRequest',
                                fieldName: 'stack'
                            ],
                            message: "Field 'stack' doesn't exist on type 'PullRequest'"
                        ]
                    ]
                ]
            }
            return [
                data: [
                    repository: [
                        jervisYaml0: [text: yaml]
                    ]
                ]
            ]
        })
        SCMHeadPrefilter prefilter = buildPrefilter(new TestableJervisFilterTrait('.jervis.yml', client))

        assertFalse(prefilter.isExcluded(createSource(), new TestPullRequestHead('60', 'main')))
        assertEquals(2, client.queries.size())
        assertTrue(client.queries[0].contains('pullRequest(number: 60)'))
        assertFalse(client.queries[1].contains('pullRequest'))
    }

    @Test
    void testPartialDataPullRequestErrorFallsBackWithoutExtraCall() {
        String yaml = '''
branches:
  only:
    - main
'''
        StubGitHubGraphQL client = new StubGitHubGraphQL({ String q, int call ->
            [
                data: [
                    repository: [
                        jervisYaml0: [text: yaml],
                        pullRequest: null
                    ]
                ],
                errors: [
                    [
                        type: 'NOT_FOUND',
                        path: ['repository', 'pullRequest'],
                        message: 'Could not resolve to a PullRequest with the number of 61.'
                    ]
                ]
            ]
        })
        SCMHeadPrefilter prefilter = buildPrefilter(new TestableJervisFilterTrait('.jervis.yml', client))

        assertFalse(prefilter.isExcluded(createSource(), new TestPullRequestHead('61', 'main')))
        assertEquals(1, client.queries.size())
    }

    @Test
    void testTransientGraphQLErrorRetriesWithStackQueryIntact() {
        String minProp = JervisFilterTrait.name + '.minRetryInterval'
        String maxProp = JervisFilterTrait.name + '.maxRetryInterval'
        String limitProp = JervisFilterTrait.name + '.retryLimit'
        String prevMin = System.getProperty(minProp)
        String prevMax = System.getProperty(maxProp)
        String prevLimit = System.getProperty(limitProp)
        System.setProperty(minProp, '1')
        System.setProperty(maxProp, '2')
        System.setProperty(limitProp, '2')
        try {
            String yaml = '''
branches:
  only:
    - main
'''
            StubGitHubGraphQL client = new StubGitHubGraphQL({ String q, int call ->
                if(call == 1) {
                    return [
                        errors: [
                            [type: 'INTERNAL', message: 'Something went wrong']
                        ]
                    ]
                }
                return [
                    data: [
                        repository: [
                            jervisYaml0: [text: yaml],
                            pullRequest: [stack: [baseRefName: 'main']]
                        ]
                    ]
                ]
            })
            SCMHeadPrefilter prefilter = buildPrefilter(new TestableJervisFilterTrait('.jervis.yml', client))

            assertFalse(prefilter.isExcluded(createSource(), new TestPullRequestHead('62', 'feat-part-1')))
            assertEquals(2, client.queries.size())
            assertTrue(client.queries[0].contains('pullRequest(number: 62)'))
            assertTrue(client.queries[1].contains('pullRequest(number: 62)'))
        } finally {
            restoreProperty(minProp, prevMin)
            restoreProperty(maxProp, prevMax)
            restoreProperty(limitProp, prevLimit)
        }
    }

    @Test
    void testMultipleYamlFilePathsWithStackedPr() {
        String yaml = '''
branches:
  only:
    - main
'''
        StubGitHubGraphQL client = new StubGitHubGraphQL({ String q, int call ->
            [
                data: [
                    repository: [
                        jervisYaml0: null,
                        jervisYaml1: [text: yaml],
                        pullRequest: [stack: [baseRefName: 'main']]
                    ]
                ]
            ]
        })
        SCMHeadPrefilter prefilter = buildPrefilter(new TestableJervisFilterTrait('.jervis.yml, .travis.yml', client))

        assertFalse(prefilter.isExcluded(createSource(), new TestPullRequestHead('70', 'feat-part-2')))
        assertEquals(1, client.queries.size())
        assertTrue(client.queries[0].contains('jervisYaml0:object(expression: "refs/pull/70/head:.jervis.yml")'))
        assertTrue(client.queries[0].contains('jervisYaml1:object(expression: "refs/pull/70/head:.travis.yml")'))
        assertTrue(client.queries[0].contains('pullRequest(number: 70)'))
    }

    private static void restoreProperty(String key, String previousValue) {
        if(previousValue == null) {
            System.clearProperty(key)
        } else {
            System.setProperty(key, previousValue)
        }
    }
}
