/**
 * A divisão do livro em capítulos, enquanto a pessoa confere.
 *
 * PROPÓSITO DE NEGÓCIO: juntar, dividir e deixar partes de fora sem mexer no texto do livro.
 *
 * INVARIANTES DO DOMÍNIO: as partes cobrem o livro inteiro, em ordem e sem buraco: `fim` de uma é o `inicio` da
 * seguinte. Parte de fora continua na lista, marcada, para nada sumir calado. Nenhuma função altera o que recebeu.
 *
 * COMPORTAMENTO EM CASO DE FALHA: posição que não existe devolve a divisão como estava.
 */

/** A divisão que o servidor sugeriu, com todas as partes dentro. */
export const comecar = (capitulos) => capitulos.map(({ titulo, inicio, fim }) => ({ titulo, inicio, fim, dentro: true }));

/** Junta a parte `i` à anterior. Se uma das duas entra na importação, o resultado entra: juntar nunca tira texto. */
export function juntar(partes, i) {
    if (i < 1 || i >= partes.length) return partes;
    const [antes, esta] = [partes[i - 1], partes[i]];
    return partes.toSpliced(i - 1, 2, { ...antes, fim: esta.fim, dentro: antes.dentro || esta.dentro });
}

/** Começa uma parte nova no parágrafo `paragrafo`, que está dentro da parte `i`. */
export function dividir(partes, i, paragrafo, titulo) {
    const parte = partes[i];
    if (!parte || paragrafo <= parte.inicio || paragrafo >= parte.fim) return partes;
    return partes.toSpliced(i, 1, { ...parte, fim: paragrafo }, { ...parte, inicio: paragrafo, titulo });
}

/** Tira a parte `i` da importação, ou a traz de volta. */
export const alternar = (partes, i) => partes.map((parte, n) => (n === i ? { ...parte, dentro: !parte.dentro } : parte));

/** O que vai para o servidor: só as partes de dentro. */
export const paraImportar = (partes) => partes.filter(parte => parte.dentro)
    .map(({ titulo, inicio, fim }) => ({ titulo, inicio, fim }));

/** Quantos parágrafos há nas partes de dentro (ou nas de fora). */
export const paragrafos = (partes, dentro) => partes.filter(parte => parte.dentro === dentro)
    .reduce((soma, parte) => soma + parte.fim - parte.inicio, 0);
