// Một matcher tìm kiếm duy nhất cho palette / tree-canvas /
// inspector-property / report: không dấu, đ/Đ thành d, nhiều token
// AND, query rỗng khớp mọi thứ. Trước P1-C mỗi nơi tự fold một kiểu
// (property search thiếu đ->d nên "dia chi" không ra "Địa chỉ").

export function foldSearchText(text: string): string {
  return text.normalize('NFD').replace(/[\u0300-\u036f]/g, '')
    .replace(/\u0111/g, 'd').replace(/\u0110/g, 'D')
    .toLowerCase().trim().replace(/\s+/g, ' ');
}

export function matchesSearch(haystack: string, query: string): boolean {
  const q = foldSearchText(query);
  if (!q) return true;
  const hay = foldSearchText(haystack);
  return q.split(' ').every((token) => hay.includes(token));
}
