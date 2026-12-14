/*
 * Copyright 2000-2009 JetBrains s.r.o.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.intellij.velocity.editorActions;

import com.intellij.java.impl.codeInsight.daemon.impl.quickfix.CreateFromUsageUtils;
import com.intellij.velocity.psi.*;
import com.intellij.velocity.psi.directives.VtlAssignment;
import com.intellij.velocity.psi.reference.VelocityNamingUtil;
import com.intellij.velocity.psi.reference.VtlReferenceExpression;
import consulo.annotation.access.RequiredReadAction;
import consulo.application.util.query.Query;
import consulo.language.psi.PsiFile;
import consulo.language.psi.PsiReference;
import consulo.language.psi.search.ReferencesSearch;
import consulo.util.lang.StringUtil;
import consulo.util.lang.ref.Ref;
import jakarta.annotation.Nonnull;

import java.util.*;
import java.util.function.Predicate;

/**
 * @author Alexey Chmutov
 */
public class TypeInferenceUtil {
    @Nonnull
    public static Collection<String> inferVariableType(@Nonnull final VtlVariable variable) {
        return inferVariableType(ReferencesSearch.search(variable));
    }

    @Nonnull
    public static Collection<String> inferVariableType(final Query<consulo.language.psi.PsiReference> query) {
        final Ref<Set<String>> intersection = consulo.util.lang.ref.Ref.create(null);
        query.forEach(new Predicate<>() {
            private boolean myIterableType = false;

            @Override
            @RequiredReadAction
            public boolean test(final PsiReference psiReference) {
                if (!(psiReference instanceof VtlReferenceExpression reference)) {
                    return true;
                }
                final VtlReferenceExpression parentReference = reference.getParentReferenceExpression();

                if (!myIterableType && parentReference != null && StringUtil.isNotEmpty(parentReference.getReferenceName())) {
                    final Set<String> classes = suggestClassesWithMember(parentReference);
                    intersect(classes, intersection);
                    return true;
                }
                if (!(reference.getParent() instanceof VtlInterpolation interpolation)) {
                    return true;
                }
                if (!(interpolation.getParent() instanceof VtlDirectiveHeader directiveHeader)) {
                    return true;
                }
                final VtlLoopVariable loopVariable = directiveHeader.findChildByClass(VtlLoopVariable.class);
                if (loopVariable == null) {
                    return true;
                }
                final Set<String> typeNames = new HashSet<>();
                for (final String typeName : inferVariableType(loopVariable)) {
                    typeNames.addAll(Arrays.asList(VtlLoopVariable.getVelocityIterables(typeName)));
                }
                if (!myIterableType && typeNames.size() > 0) {
                    myIterableType = true;
                    if(!intersection.isNull()) {
                        intersection.set(null);
                    }
                }

                intersect(typeNames, intersection);
                return true;
            }
        });
        return intersection.isNull() ? Collections.<String>emptySet() : intersection.get();
    }

    @RequiredReadAction
    public static Set<String> suggestClassesWithMember(final VtlReferenceExpression reference) {
        final PsiFile file = reference.getElement().getContainingFile();
        final String referenceName = reference.getReferenceName();
        final Set<String> classes = new HashSet<>();
        consulo.language.psi.PsiElement parent = reference.getParent();
        if (parent instanceof VtlMethodCallExpression) {
            CreateFromUsageUtils.addClassesWithMember(referenceName, file, classes, true, false);
            CreateFromUsageUtils.addClassesWithMember(referenceName, file, classes, true, true);
            return classes;
        }
        String[] accessors;
        if (parent instanceof VtlAssignment) {
            accessors = VelocityNamingUtil.suggestSetterNames(referenceName);
        } else if (parent instanceof VtlInterpolation) {
            accessors = VelocityNamingUtil.suggestGetterNames(referenceName);
        } else {
            return classes;
        }
        for (String accessor : accessors) {
            CreateFromUsageUtils.addClassesWithMember(accessor, file, classes, true, false);
            CreateFromUsageUtils.addClassesWithMember(accessor, file, classes, true, true);
        }
        return classes;
    }

    private static void intersect(final Set<String> classes, final consulo.util.lang.ref.Ref<Set<String>> to) {
        if (to.isNull()) {
            to.set(classes);
        } else {
            to.get().retainAll(classes);
        }
    }
}
