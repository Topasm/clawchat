import { fireEvent, render, screen } from '@testing-library/react';
import { MemoryRouter, useLocation } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import type { NeedsYouItem } from '../../../utils/needsYou';
import NeedsYouCard from '../NeedsYouCard';

const mocks = vi.hoisted(() => ({ items: [] as unknown[] }));
vi.mock('../../../hooks/useNeedsYou', () => ({ default: () => ({ items: mocks.items }) }));

const item = (id: string, kind: NeedsYouItem['kind']): NeedsYouItem => ({
  id,
  kind,
  title: `Work ${id}`,
  projectId: 'p1',
  projectTitle: 'Thesis',
  since: new Date().toISOString(),
});

function Where() {
  const { pathname, search } = useLocation();
  return <output>{pathname + search}</output>;
}

const renderCard = () =>
  render(
    <MemoryRouter initialEntries={['/schedule/today']}>
      <NeedsYouCard />
      <Where />
    </MemoryRouter>,
  );

describe('NeedsYouCard', () => {
  beforeEach(() => {
    mocks.items = [];
  });

  it('is not there when nothing waits', () => {
    renderCard();
    expect(screen.queryByRole('region')).not.toBeInTheDocument();
  });

  it('opens Progress at the item picked', () => {
    mocks.items = [item('a', 'question'), item('b', 'review')];
    renderCard();
    expect(screen.queryByRole('button', { name: 'See all' })).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: /Work b.*Needs your review · Thesis/ }));
    expect(screen.getByRole('status')).toHaveTextContent('/attention?item=b');
  });

  it('shows three and says how many there are', () => {
    mocks.items = ['a', 'b', 'c', 'd'].map((id) => item(id, 'decision'));
    renderCard();
    expect(screen.getByRole('heading', { name: /Needs you\s*4/ })).toBeInTheDocument();
    expect(screen.queryByText('Work d')).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'See all' }));
    expect(screen.getByRole('status')).toHaveTextContent('/attention');
  });
});
