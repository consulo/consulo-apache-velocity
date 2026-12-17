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

import com.intellij.velocity.VtlReferenceContributor;
import com.intellij.velocity.psi.PsiUtil;
import com.intellij.velocity.psi.VtlCompositeElementTypes;
import com.intellij.velocity.psi.VtlImplicitVariable;
import com.intellij.velocity.psi.VtlLanguage;
import com.intellij.velocity.psi.directives.VtlDirective;
import com.intellij.velocity.psi.directives.VtlSet;
import com.intellij.velocity.psi.files.VtlFile;
import com.intellij.velocity.psi.reference.VtlReferenceExpression;
import consulo.annotation.access.RequiredReadAction;
import consulo.annotation.component.ExtensionImpl;
import consulo.apache.velocity.icon.VelocityIconGroup;
import consulo.application.ReadAction;
import consulo.document.util.TextRange;
import consulo.language.Language;
import consulo.language.editor.completion.*;
import consulo.language.editor.completion.lookup.LookupElement;
import consulo.language.editor.completion.lookup.LookupElementBuilder;
import consulo.language.editor.completion.lookup.TailTypeDecorator;
import consulo.language.pattern.ElementPattern;
import consulo.language.pattern.PsiElementPattern;
import consulo.language.psi.PsiComment;
import consulo.language.psi.PsiElement;
import consulo.language.util.ProcessingContext;
import consulo.util.dataholder.Key;
import jakarta.annotation.Nonnull;

import java.util.Collection;

import static consulo.language.pattern.PlatformPatterns.psiElement;

/**
 * @author Alexey Chmutov
 */
@ExtensionImpl
public class VtlCompletionContributor extends CompletionContributor {
    private static final Key<VtlDirective> DIRECTIVE_KEY = Key.create("VtlDirectiveKey");

    public VtlCompletionContributor() {
        registerDirectiveNameCompletionProvider();
        registerInferredClassNameCompletionProvider();
        registerWritablePropertyNameCompletionProvider();
    }

    @Override
    public void beforeCompletion(@Nonnull CompletionInitializationContext context) {
        int offset = context.getStartOffset();
        if (offset == 0 || !context.getFile().getViewProvider().getLanguages().contains(VtlLanguage.INSTANCE)) {
            return;
        }
        CharSequence chars = context.getEditor().getDocument().getCharsSequence();
        char currChar;
        do {
            currChar = chars.charAt(--offset);
        }
        while (offset > 0 && (Character.isLetterOrDigit(currChar) || currChar == '-' || currChar == '_'));
        String dummyId;
        if (currChar == '#') {
            dummyId = "dummyId()";
        }
        else if (currChar == '{' && offset > 0 && chars.charAt(offset - 1) == '#') {
            dummyId = "dummyId}()";
        }
        else {
            boolean upperCase = offset + 1 < chars.length() && Character.isUpperCase(chars.charAt(offset + 1));
            dummyId = upperCase ? "DummyId" : "dummyId";
        }
        context.setDummyIdentifier(dummyId);
    }

    private void registerDirectiveNameCompletionProvider() {
        PsiElementPattern.Capture<PsiElement> directiveStartingSharp =
            psiElement().withText("#").withParent(psiElement(VtlDirective.class).save(DIRECTIVE_KEY));
        ElementPattern<PsiElement> sharpPattern = psiElement().afterLeaf(directiveStartingSharp);
        ElementPattern<PsiElement> sharpBracePattern =
            psiElement().afterLeaf(psiElement().withText("{").afterLeaf(directiveStartingSharp));

        extend(CompletionType.BASIC, sharpPattern, new DirectiveNameCompletionProvider(false));
        extend(CompletionType.BASIC, sharpBracePattern, new DirectiveNameCompletionProvider(true));
    }

    private static class DirectiveNameCompletionProvider implements CompletionProvider {
        private final boolean myClosingBraceNeeded;

        public DirectiveNameCompletionProvider(boolean closingBraceNeeded) {
            super();
            myClosingBraceNeeded = closingBraceNeeded;
        }

        @Override
        @RequiredReadAction
        public void addCompletions(
            @Nonnull CompletionParameters parameters,
            ProcessingContext context,
            @Nonnull CompletionResultSet result
        ) {
            result.stopHere();
            final VtlDirective directive = context.get(DIRECTIVE_KEY);
            for (final String name : VtlDirective.DIRECTIVE_NAMES) {
                if (!VtlDirective.Validator.isAllowed(directive, name)) {
                    continue;
                }
                LookupElement element = LookupElementBuilder.create(name).withIcon(VelocityIconGroup.sharp()).withBoldness(true);
                result.addElement(TailTypeDecorator.withTail(element, new VtlTailType(myClosingBraceNeeded) {
                    @Override
                    protected boolean openingParenNeeded() {
                        return VtlDirective.Validator.areParenthesesNeeded(directive, name);
                    }
                }));
            }
            if (parameters.getPosition().getParent() instanceof VtlReferenceExpression ref) {
                for (Object variant : ref.getVariants()) {
                    assert variant instanceof LookupElement;
                    result.addElement((LookupElement) variant);
                }
            }
        }
    }

    private void registerInferredClassNameCompletionProvider() {
        extend(CompletionType.SMART, VtlReferenceContributor.VTLVARIABLE_COMMENT, new CompletionProvider() {
            @Override
            @RequiredReadAction
            public void addCompletions(
                @Nonnull CompletionParameters parameters,
                ProcessingContext context,
                @Nonnull CompletionResultSet _result
            ) {
                PsiComment element = (PsiComment) parameters.getPosition();
                String text = element.getText();
                TextRange typeNameRange = VtlReferenceContributor.findTypeNameRange(text);
                int offset = parameters.getOffset() - element.getTextRange().getStartOffset();
                if (typeNameRange != null && typeNameRange.contains(offset)) {
                    CompletionResultSet result = _result.withPrefixMatcher(text.substring(typeNameRange.getStartOffset(), offset));

                    VtlFile originalFile = (VtlFile) parameters.getOriginalFile();
                    VtlImplicitVariable originalVariable = ReadAction.compute(() -> {
                        String[] varNameAndTypeAndScopeFilePath = VtlFile.findVariableNameAndTypeAndScopeFilePath(text);
                        return varNameAndTypeAndScopeFilePath == null
                            ? null
                            : originalFile.findImplicitVariable(varNameAndTypeAndScopeFilePath[0]);
                    });
                    assert originalVariable != null;

                    Collection<String> types = TypeInferenceUtil.inferVariableType(originalVariable);
                    addInferredTypeItems(element, result, types);
                }
            }

            private void addInferredTypeItems(PsiComment element, CompletionResultSet result, Collection<String> typeNames) {
                for (String typeName : typeNames) {
                    LookupElement lookupElement = PsiUtil.createPsiTypeLookupElement(element, typeName);
                    if (lookupElement == null) {
                        continue;
                    }
                    ReadAction.run(() -> result.addElement(lookupElement));
                }
            }
        });
    }

    private void registerWritablePropertyNameCompletionProvider() {
        PsiElementPattern.Capture<PsiElement> propertyToBeSet =
            psiElement().withParent(psiElement(VtlCompositeElementTypes.REFERENCE_EXPRESSION).withParent(VtlSet.class));

        extend(
            CompletionType.SMART,
            propertyToBeSet,
            (parameters, context, result) -> {
                result.stopHere();
                if (parameters.getPosition().getParent() instanceof VtlReferenceExpression ref) {
                    for (Object variant : ref.getVariants(true)) {
                        assert variant instanceof LookupElement;
                        result.addElement((LookupElement) variant);
                    }
                }
            }
        );
    }

    @Nonnull
    @Override
    public Language getLanguage() {
        return VtlLanguage.INSTANCE;
    }
}
