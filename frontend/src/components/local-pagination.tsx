import { Button } from "@/components/ui/button"
import { Pagination, PaginationContent, PaginationItem } from "@/components/ui/pagination"

export function LocalPagination({ page, pages, onChange, label }: { page: number; pages: number; onChange: (page: number) => void; label: string }) {
  if (pages <= 1) return null
  return <Pagination aria-label={label}><PaginationContent><PaginationItem><Button size="sm" variant="outline" disabled={page === 0} onClick={() => onChange(page - 1)}>Anterior</Button></PaginationItem><PaginationItem><span className="px-3 text-sm text-muted-foreground">Página {page + 1} de {pages}</span></PaginationItem><PaginationItem><Button size="sm" variant="outline" disabled={page + 1 >= pages} onClick={() => onChange(page + 1)}>Siguiente</Button></PaginationItem></PaginationContent></Pagination>
}
